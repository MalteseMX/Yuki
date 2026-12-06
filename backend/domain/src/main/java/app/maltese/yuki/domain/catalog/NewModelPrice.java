package app.maltese.yuki.domain.catalog;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;

public record NewModelPrice(
        String modelName,
        long inputMicrosPer1M,
        long cachedInputMicrosPer1M,
        long outputMicrosPer1M,
        Instant effectiveFrom
) {

    public NewModelPrice {
        DomainPreconditions.requireNonBlank(modelName, "modelName");
        DomainPreconditions.requireNonNegative(inputMicrosPer1M, "inputMicrosPer1M");
        DomainPreconditions.requireNonNegative(cachedInputMicrosPer1M, "cachedInputMicrosPer1M");
        DomainPreconditions.requireNonNegative(outputMicrosPer1M, "outputMicrosPer1M");
        effectiveFrom = effectiveFrom == null ? Instant.now() : effectiveFrom;
    }
}
