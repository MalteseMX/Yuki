package app.maltese.yuki.api.auth;

import java.util.UUID;

public record AuthPrincipal(
        UUID subjectId,
        UUID sessionId,
        String email,
        boolean admin,
        String role
) {
}
