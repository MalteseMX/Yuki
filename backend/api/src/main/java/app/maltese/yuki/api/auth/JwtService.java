package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Pure-JDK HS256 JWT issuer/verifier and opaque refresh token generator.
 */
public final class JwtService {

    private static final String HEADER_B64 = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] secretBytes;
    private final Duration accessTtl;
    private final Duration refreshTtl;
    private final ObjectMapper mapper;
    private final Clock clock;

    public JwtService(String secret, Duration accessTtl, Duration refreshTtl, ObjectMapper mapper, Clock clock) {
        if (secret == null || secret.length() < 32) {
            throw new IllegalArgumentException("JWT secret must be at least 32 characters");
        }
        this.secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        this.accessTtl = accessTtl == null ? Duration.ofHours(1) : accessTtl;
        this.refreshTtl = refreshTtl == null ? Duration.ofDays(30) : refreshTtl;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public Duration accessTtl() {
        return accessTtl;
    }

    public Duration refreshTtl() {
        return refreshTtl;
    }

    public String issueAccessToken(AuthPrincipal principal) {
        return issueAccessToken(principal, accessTtl);
    }

    public String issueAccessToken(AuthPrincipal principal, Duration ttlOverride) {
        Duration effectiveTtl = (ttlOverride == null || ttlOverride.isZero() || ttlOverride.isNegative())
                ? accessTtl
                : ttlOverride;
        Instant now = clock.instant();
        Instant exp = now.plus(effectiveTtl);
        ObjectNode claims = mapper.createObjectNode();
        claims.put("sub", principal.subjectId().toString());
        if (principal.sessionId() != null) {
            claims.put("sid", principal.sessionId().toString());
        }
        claims.put("email", principal.email());
        claims.put("adm", principal.admin());
        claims.put("role", principal.role());
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", exp.getEpochSecond());

        String payloadB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mapper.writeValueAsString(claims).getBytes(StandardCharsets.UTF_8));
        String signingInput = HEADER_B64 + "." + payloadB64;
        String sigB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(hmacSha256(signingInput));
        return signingInput + "." + sigB64;
    }

    public AuthPrincipal verifyAccessToken(String token) {
        if (token == null || token.isBlank()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "missing bearer token");
        }
        String[] parts = token.trim().split("\\.");
        if (parts.length != 3 || !HEADER_B64.equals(parts[0])) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "invalid access token");
        }
        byte[] expectedSig = hmacSha256(parts[0] + "." + parts[1]);
        byte[] providedSig;
        try {
            providedSig = Base64.getUrlDecoder().decode(parts[2]);
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "malformed token signature");
        }
        if (!MessageDigest.isEqual(expectedSig, providedSig)) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "invalid token signature");
        }
        try {
            String json = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            JsonNode claims = mapper.readTree(json);
            long exp = claims.path("exp").asLong(0L);
            if (exp <= clock.instant().getEpochSecond()) {
                throw new ApiException(ErrorCode.UNAUTHORIZED, "access token expired");
            }
            UUID sub = UUID.fromString(claims.path("sub").asString());
            String sidRaw = claims.path("sid").asString("");
            UUID sid = sidRaw.isBlank() ? null : UUID.fromString(sidRaw);
            return new AuthPrincipal(
                    sub,
                    sid,
                    claims.path("email").asString(""),
                    claims.path("adm").asBoolean(false),
                    claims.path("role").asString("user"));
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "invalid token claims");
        }
    }

    public String generateRefreshToken() {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        return "yrf_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    public String sha256Hex(String token) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private byte[] hmacSha256(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secretBytes, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}
