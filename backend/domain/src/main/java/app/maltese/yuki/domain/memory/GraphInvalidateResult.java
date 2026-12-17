package app.maltese.yuki.domain.memory;

public record GraphInvalidateResult(
        int invalidatedEdgeCount,
        int mergedEntityCount
) {

    public GraphInvalidateResult {
        if (invalidatedEdgeCount < 0) {
            throw new IllegalArgumentException("invalidatedEdgeCount must be >= 0");
        }
        if (mergedEntityCount < 0) {
            throw new IllegalArgumentException("mergedEntityCount must be >= 0");
        }
    }

    public static GraphInvalidateResult zero() {
        return new GraphInvalidateResult(0, 0);
    }
}
