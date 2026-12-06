package app.maltese.yuki.api.stream;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.agent.RunEventType;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Virtual-thread HTTP SSE hub backed by Redis Streams + a single node-level Redis Pub/Sub
 * wakeup listener ({@code yuki:wakeup:run} and {@code yuki:wakeup:user}).
 *
 * <p>Guarantees lossless {@code Last-Event-ID} resume without per-connection Redis Pub/Sub sockets
 * or busy-polling loops.
 */
public final class SseStreamHub {

    private static final Logger log = LoggerFactory.getLogger(SseStreamHub.class);
    private static final Duration EMITTER_TIMEOUT = Duration.ofMinutes(30);
    private static final Duration KEEPALIVE_INTERVAL = Duration.ofSeconds(15);

    private final RedisStreamReader reader;
    private final RedisKeys keys;
    private final ExecutorService virtualThreads;
    private final ConcurrentHashMap<String, Set<BlockingQueue<Boolean>>> runWaiters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<BlockingQueue<Boolean>>> userWaiters = new ConcurrentHashMap<>();

    public SseStreamHub(RedisStreamReader reader, RedisKeys keys) {
        this.reader = DomainPreconditions.requireNonNull(reader, "reader");
        this.keys = DomainPreconditions.requireNonNull(keys, "keys");
        this.virtualThreads = Executors.newVirtualThreadPerTaskExecutor();
    }

    /**
     * Called by the single node-level Redis Pub/Sub listener when a new event lands in a run stream.
     */
    public void onRunWakeup(String runId) {
        wake(runWaiters, runId);
    }

    /**
     * Called by the single node-level Redis Pub/Sub listener when a new event lands in a user stream.
     */
    public void onUserWakeup(String userId) {
        wake(userWaiters, userId);
    }

    public SseEmitter openRunStream(UUID runId, String lastEventId) {
        DomainPreconditions.requireNonNull(runId, "runId");
        return openEmitter(keys.runStream(runId), runId.toString(), true, lastEventId);
    }

    public SseEmitter openUserStream(UUID userId, String lastEventId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        return openEmitter(keys.userStream(userId), userId.toString(), false, lastEventId);
    }

    /**
     * Core streaming loop reusable directly in integration tests as well as {@link SseEmitter}.
     */
    public void streamEvents(
            String streamKey,
            String subscriberKey,
            boolean isRunStream,
            String initialLastEventId,
            Duration keepaliveInterval,
            Consumer<StreamFrame> onFrame,
            Runnable onKeepalive,
            BooleanSupplier stopRequested) {
        ConcurrentHashMap<String, Set<BlockingQueue<Boolean>>> map = isRunStream ? runWaiters : userWaiters;
        BlockingQueue<Boolean> signal = new ArrayBlockingQueue<>(1);
        map.computeIfAbsent(subscriberKey, k -> ConcurrentHashMap.newKeySet()).add(signal);

        String cursor = initialLastEventId;
        long keepaliveMs = Math.max(50L, (keepaliveInterval == null ? KEEPALIVE_INTERVAL : keepaliveInterval).toMillis());
        try {
            while (!stopRequested.getAsBoolean() && !Thread.currentThread().isInterrupted()) {
                boolean drainedAny = false;
                while (!stopRequested.getAsBoolean()) {
                    List<StreamFrame> batch = reader.readAfter(streamKey, cursor);
                    if (batch.isEmpty()) {
                        break;
                    }
                    drainedAny = true;
                    for (StreamFrame frame : batch) {
                        cursor = frame.id();
                        onFrame.accept(frame);
                        if (isRunStream && RunEventType.RUN_COMPLETED.wireValue().equals(frame.event())) {
                            return;
                        }
                        if (stopRequested.getAsBoolean()) {
                            return;
                        }
                    }
                }
                if (stopRequested.getAsBoolean()) {
                    return;
                }
                Boolean woken = signal.poll(keepaliveMs, TimeUnit.MILLISECONDS);
                if (woken == null && !drainedAny && onKeepalive != null && !stopRequested.getAsBoolean()) {
                    onKeepalive.run();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            Set<BlockingQueue<Boolean>> set = map.get(subscriberKey);
            if (set != null) {
                set.remove(signal);
                if (set.isEmpty()) {
                    map.remove(subscriberKey, set);
                }
            }
        }
    }

    private SseEmitter openEmitter(String streamKey, String subscriberKey, boolean isRunStream, String lastEventId) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT.toMillis());
        AtomicBoolean closed = new AtomicBoolean(false);
        Runnable markClosed = () -> closed.set(true);
        emitter.onCompletion(markClosed);
        emitter.onTimeout(() -> {
            closed.set(true);
            emitter.complete();
        });
        emitter.onError(ex -> closed.set(true));

        virtualThreads.submit(() -> {
            try {
                streamEvents(
                        streamKey,
                        subscriberKey,
                        isRunStream,
                        lastEventId,
                        KEEPALIVE_INTERVAL,
                        frame -> {
                            try {
                                emitter.send(SseEmitter.event()
                                        .id(frame.id())
                                        .name(frame.event())
                                        .data(frame.data()));
                            } catch (IOException ioEx) {
                                closed.set(true);
                            }
                        },
                        () -> {
                            try {
                                emitter.send(SseEmitter.event().comment("keepalive"));
                            } catch (IOException ioEx) {
                                closed.set(true);
                            }
                        },
                        closed::get);
                if (!closed.get()) {
                    emitter.complete();
                }
            } catch (RuntimeException ex) {
                log.debug("SSE stream terminated for {}: {}", streamKey, ex.getMessage());
                if (!closed.get()) {
                    emitter.completeWithError(ex);
                }
            }
        });
        return emitter;
    }

    private static void wake(ConcurrentHashMap<String, Set<BlockingQueue<Boolean>>> map, String key) {
        if (key == null || key.isBlank()) {
            return;
        }
        Set<BlockingQueue<Boolean>> waiters = map.get(key.trim());
        if (waiters == null || waiters.isEmpty()) {
            return;
        }
        for (BlockingQueue<Boolean> q : waiters) {
            q.offer(Boolean.TRUE);
        }
    }

    @PreDestroy
    public void shutdown() {
        virtualThreads.shutdownNow();
    }
}
