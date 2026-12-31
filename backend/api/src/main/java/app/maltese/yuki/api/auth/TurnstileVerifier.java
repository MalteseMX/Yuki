package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * Server-side verifier for Cloudflare Turnstile single-use human verification tokens
 * ({@code POST https://challenges.cloudflare.com/turnstile/v0/siteverify}).
 * Strictly fail-closed on missing tokens, invalid signatures, hostname mismatches, or network errors.
 */
public final class TurnstileVerifier {

    private static final Logger log = LoggerFactory.getLogger(TurnstileVerifier.class);
    public static final String DEFAULT_VERIFY_URL = "https://challenges.cloudflare.com/turnstile/v0/siteverify";

    private final URI verifyUri;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;

    public TurnstileVerifier(ObjectMapper mapper) {
        this(DEFAULT_VERIFY_URL, null, mapper);
    }

    public TurnstileVerifier(String verifyUrl, HttpClient httpClient, ObjectMapper mapper) {
        String effectiveUrl = (verifyUrl == null || verifyUrl.isBlank()) ? DEFAULT_VERIFY_URL : verifyUrl.trim();
        this.verifyUri = URI.create(effectiveUrl);
        this.httpClient = httpClient == null
                ? HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(8))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build()
                : httpClient;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public void verify(
            String secretKey,
            String token,
            String remoteIp,
            String expectedAction,
            List<String> allowedHostnames) {
        if (secretKey == null || secretKey.isBlank()) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "human verification is enabled but secret key is missing");
        }
        if (token == null || token.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "human verification is required");
        }
        String trimmedToken = token.trim();
        if (trimmedToken.length() > 4096) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "invalid human verification token");
        }

        StringBuilder form = new StringBuilder();
        form.append("secret=").append(encode(secretKey.trim()));
        form.append("&response=").append(encode(trimmedToken));
        if (remoteIp != null && !remoteIp.isBlank()) {
            form.append("&remoteip=").append(encode(remoteIp.trim()));
        }

        HttpRequest req = HttpRequest.newBuilder(verifyUri)
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form.toString(), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> resp;
        try {
            resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "human verification timed out, please retry");
        } catch (IOException ex) {
            log.warn("Cloudflare Turnstile siteverify network failure: {}", ex.getMessage());
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "human verification service unavailable, please retry");
        }

        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            log.warn("Cloudflare Turnstile siteverify returned HTTP {}", resp.statusCode());
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "human verification failed, please retry");
        }

        JsonNode body;
        try {
            body = mapper.readTree(resp.body());
        } catch (RuntimeException ex) {
            log.warn("Cloudflare Turnstile returned invalid JSON: {}", ex.getMessage());
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "human verification failed, please retry");
        }

        if (!body.path("success").asBoolean(false)) {
            log.info("Cloudflare Turnstile rejected token errorCodes={}", body.path("error-codes"));
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "human verification failed or expired, please retry");
        }

        String actualAction = body.path("action").asString("").trim();
        if (expectedAction != null && !expectedAction.isBlank()
                && !actualAction.isBlank()
                && !expectedAction.equalsIgnoreCase(actualAction)) {
            log.warn("Turnstile action mismatch expected={} actual={}", expectedAction, actualAction);
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "human verification action mismatch, please retry");
        }

        if (allowedHostnames != null && !allowedHostnames.isEmpty()) {
            String actualHost = body.path("hostname").asString("").trim().toLowerCase(Locale.ROOT);
            boolean matched = allowedHostnames.stream()
                    .filter(h -> h != null && !h.isBlank())
                    .map(h -> h.trim().toLowerCase(Locale.ROOT))
                    .anyMatch(actualHost::equals);
            if (!matched) {
                log.warn("Turnstile hostname mismatch hostname={} allowed={}", actualHost, allowedHostnames);
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "human verification domain mismatch");
            }
        }
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
