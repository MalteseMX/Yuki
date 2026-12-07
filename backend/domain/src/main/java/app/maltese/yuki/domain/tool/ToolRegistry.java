package app.maltese.yuki.domain.tool;

import java.util.List;
import java.util.Optional;

public interface ToolRegistry {

    void register(ToolHandler handler);

    Optional<ToolHandler> find(String name);

    List<ToolSpec> listSpecs();
}
