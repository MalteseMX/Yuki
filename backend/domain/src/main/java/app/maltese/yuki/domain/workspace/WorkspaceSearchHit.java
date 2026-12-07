package app.maltese.yuki.domain.workspace;

public record WorkspaceSearchHit(
        WorkspaceNode node,
        int lineNumber,
        String snippet
) {
}
