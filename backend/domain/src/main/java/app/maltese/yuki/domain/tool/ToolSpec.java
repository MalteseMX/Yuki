package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;

/**
 * Declarative specification of a callable tool exposed to LLM models and PTC scripts.
 */
public record ToolSpec(
        String name,
        String description,
        JsonObject parametersSchema,
        ToolRisk risk,
        ProgramAccess programAccess
) {

    public ToolSpec {
        DomainPreconditions.requireNonBlank(name, "name");
        description = description == null ? "" : description;
        parametersSchema = parametersSchema == null ? JsonObject.EMPTY_OBJECT : parametersSchema;
        risk = risk == null ? ToolRisk.SAFE : risk;
        programAccess = programAccess == null ? ProgramAccess.NONE : programAccess;
    }
}
