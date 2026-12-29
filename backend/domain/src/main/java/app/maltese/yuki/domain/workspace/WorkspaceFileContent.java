package app.maltese.yuki.domain.workspace;

import java.nio.charset.StandardCharsets;

public record WorkspaceFileContent(
        WorkspaceNode node,
        byte[] bytes,
        String textContent
) {

    public WorkspaceFileContent {
        bytes = bytes == null ? new byte[0] : bytes.clone();
        textContent = textContent == null ? new String(bytes, StandardCharsets.UTF_8) : textContent;
    }

    @Override
    public byte[] bytes() {
        return bytes.clone();
    }

    public boolean isText() {
        return node != null && isTextMime(node.mimeType());
    }

    public static boolean isTextMime(String mimeType) {
        if (mimeType == null) {
            return false;
        }
        return mimeType.startsWith("text/")
                || mimeType.equals("application/json")
                || mimeType.equals("application/xml")
                || mimeType.equals("image/svg+xml");
    }
}
