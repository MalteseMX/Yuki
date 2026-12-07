package app.maltese.yuki.execution.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolRegistry;
import app.maltese.yuki.domain.tool.ToolSpec;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class DefaultToolRegistry implements ToolRegistry {

    private final ConcurrentHashMap<String, ToolHandler> handlers = new ConcurrentHashMap<>();

    @Override
    public void register(ToolHandler handler) {
        DomainPreconditions.requireNonNull(handler, "handler");
        String name = handler.spec().name();
        handlers.put(name, handler);
    }

    @Override
    public Optional<ToolHandler> find(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(handlers.get(name));
    }

    @Override
    public List<ToolSpec> listSpecs() {
        return handlers.values().stream()
                .map(ToolHandler::spec)
                .sorted((a, b) -> a.name().compareTo(b.name()))
                .toList();
    }
}
