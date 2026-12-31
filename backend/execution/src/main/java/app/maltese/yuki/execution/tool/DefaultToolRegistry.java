package app.maltese.yuki.execution.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolRegistry;
import app.maltese.yuki.domain.tool.ToolSpec;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

public final class DefaultToolRegistry implements ToolRegistry {

    private record Entry(ToolHandler handler, BooleanSupplier enabled) {
        boolean isEnabled() {
            return enabled == null || enabled.getAsBoolean();
        }
    }

    private final ConcurrentHashMap<String, Entry> handlers = new ConcurrentHashMap<>();

    @Override
    public void register(ToolHandler handler) {
        register(handler, () -> true);
    }

    public void register(ToolHandler handler, BooleanSupplier enabled) {
        DomainPreconditions.requireNonNull(handler, "handler");
        String name = handler.spec().name();
        handlers.put(name, new Entry(handler, enabled));
    }

    @Override
    public Optional<ToolHandler> find(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        Entry entry = handlers.get(name);
        if (entry == null || !entry.isEnabled()) {
            return Optional.empty();
        }
        return Optional.of(entry.handler());
    }

    @Override
    public List<ToolSpec> listSpecs() {
        return handlers.values().stream()
                .filter(Entry::isEnabled)
                .map(e -> e.handler().spec())
                .sorted((a, b) -> a.name().compareTo(b.name()))
                .toList();
    }
}
