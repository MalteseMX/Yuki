package app.maltese.yuki.execution.ptc;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.tool.ProgramRuntimeClient;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.execution.ptc.proto.HostMessage;
import app.maltese.yuki.execution.ptc.proto.JsRuntimeServiceGrpc;
import app.maltese.yuki.execution.ptc.proto.ProgramFinished;
import app.maltese.yuki.execution.ptc.proto.RuntimeMessage;
import app.maltese.yuki.execution.ptc.proto.StartProgram;
import app.maltese.yuki.execution.ptc.proto.ToolCallRequest;
import app.maltese.yuki.execution.ptc.proto.ToolCallResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * {@code grpc-java} bidirectional streaming client targeting the Rust {@code sandbox/js_runtime}
 * sidecar ({@code yuki.ptc.v1.JsRuntimeService/ExecuteProgram}).
 */
public final class GrpcJsRuntimeClient implements ProgramRuntimeClient, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(GrpcJsRuntimeClient.class);

    static final Metadata.Key<String> TRACEPARENT_KEY =
            Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER);

    private final ManagedChannel channel;
    private final boolean ownsChannel;
    private final Supplier<String> traceparentSupplier;

    public GrpcJsRuntimeClient(String target) {
        this(target, null);
    }

    public GrpcJsRuntimeClient(String target, Supplier<String> traceparentSupplier) {
        DomainPreconditions.requireNonBlank(target, "target");
        this.channel = ManagedChannelBuilder.forTarget(target.trim())
                .usePlaintext()
                .build();
        this.ownsChannel = true;
        this.traceparentSupplier = traceparentSupplier;
    }

    public GrpcJsRuntimeClient(ManagedChannel channel) {
        this(channel, null);
    }

    public GrpcJsRuntimeClient(ManagedChannel channel, Supplier<String> traceparentSupplier) {
        this.channel = DomainPreconditions.requireNonNull(channel, "channel");
        this.ownsChannel = false;
        this.traceparentSupplier = traceparentSupplier;
    }

    @Override
    public ProgramExecutionResult execute(ProgramExecutionRequest request, ToolCallback callback) {
        DomainPreconditions.requireNonNull(request, "request");
        DomainPreconditions.requireNonNull(callback, "callback");

        JsRuntimeServiceGrpc.JsRuntimeServiceStub stub = JsRuntimeServiceGrpc.newStub(channel)
                .withDeadlineAfter(request.timeoutMs() + 5_000L, TimeUnit.MILLISECONDS);
        String traceparent = traceparentSupplier == null ? null : traceparentSupplier.get();
        if (traceparent != null && !traceparent.isBlank()) {
            Metadata headers = new Metadata();
            headers.put(TRACEPARENT_KEY, traceparent.trim());
            stub = stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
        }

        List<String> logs = Collections.synchronizedList(new ArrayList<>());
        CompletableFuture<ProgramExecutionResult> done = new CompletableFuture<>();
        AtomicReference<StreamObserver<HostMessage>> reqObserverRef = new AtomicReference<>();
        ExecutorService callbackExecutor = Executors.newVirtualThreadPerTaskExecutor();

        StreamObserver<RuntimeMessage> respObserver = new StreamObserver<>() {
            @Override
            public void onNext(RuntimeMessage message) {
                switch (message.getPayloadCase()) {
                    case LOG_LINE -> logs.add("[" + message.getLogLine().getLevel() + "] "
                            + message.getLogLine().getMessage());
                    case TOOL_REQUEST -> {
                        ToolCallRequest toolReq = message.getToolRequest();
                        callbackExecutor.submit(() -> handleToolRequest(toolReq));
                    }
                    case FINISHED -> {
                        ProgramFinished fin = message.getFinished();
                        done.complete(new ProgramExecutionResult(
                                fin.getSuccess(),
                                fin.getOutput(),
                                fin.getError(),
                                List.copyOf(logs),
                                fin.getToolCallsExecuted()));
                        StreamObserver<HostMessage> reqObs = reqObserverRef.get();
                        if (reqObs != null) {
                            synchronized (reqObs) {
                                try {
                                    reqObs.onCompleted();
                                } catch (RuntimeException ex) {
                                    log.debug("Failed to complete gRPC request observer cleanly: {}", ex.getMessage());
                                }
                            }
                        }
                    }
                    default -> {
                    }
                }
            }

            private void handleToolRequest(ToolCallRequest toolReq) {
                ToolResult result;
                try {
                    result = callback.invoke(
                            toolReq.getCallIndex(),
                            toolReq.getToolName(),
                            toolReq.getArgumentsJson());
                } catch (RuntimeException ex) {
                    result = ToolResult.failed("Host tool callback failed: " + ex.getMessage());
                }
                HostMessage reply = HostMessage.newBuilder()
                        .setToolResponse(ToolCallResponse.newBuilder()
                                .setCallIndex(toolReq.getCallIndex())
                                .setOutput(result.output())
                                .setIsError(result.error())
                                .build())
                        .build();
                StreamObserver<HostMessage> reqObs = reqObserverRef.get();
                if (reqObs != null) {
                    synchronized (reqObs) {
                        reqObs.onNext(reply);
                    }
                }
            }

            @Override
            public void onError(Throwable t) {
                done.complete(new ProgramExecutionResult(
                        false, "", "gRPC js_runtime stream error: " + t.getMessage(), List.copyOf(logs), 0));
            }

            @Override
            public void onCompleted() {
                if (!done.isDone()) {
                    done.complete(new ProgramExecutionResult(
                            false, "", "gRPC js_runtime stream closed before ProgramFinished", List.copyOf(logs), 0));
                }
            }
        };

        StreamObserver<HostMessage> requestObserver = stub.executeProgram(respObserver);
        reqObserverRef.set(requestObserver);

        StartProgram start = StartProgram.newBuilder()
                .setRunId(request.runId().toString())
                .setParentToolCallId(request.parentToolCallId().toString())
                .setCode(request.code())
                .addAllAvailableTools(request.availableTools())
                .setTimeoutMs(request.timeoutMs())
                .setMaxToolCalls(request.maxToolCalls())
                .build();

        synchronized (requestObserver) {
            requestObserver.onNext(HostMessage.newBuilder().setStart(start).build());
        }

        try {
            return done.get(request.timeoutMs() + 5_000L, TimeUnit.MILLISECONDS);
        } catch (Exception ex) {
            return new ProgramExecutionResult(
                    false, "", "Timed out or interrupted executing PTC program: " + ex.getMessage(),
                    List.copyOf(logs), 0);
        } finally {
            callbackExecutor.shutdownNow();
        }
    }

    @Override
    public void close() {
        if (ownsChannel) {
            channel.shutdownNow();
        }
    }
}
