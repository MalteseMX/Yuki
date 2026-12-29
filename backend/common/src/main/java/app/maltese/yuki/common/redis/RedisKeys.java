package app.maltese.yuki.common.redis;

import java.util.UUID;

/**
 * Redis key and Pub/Sub channel naming shared across api and worker.
 *
 * <p>Keys follow {@code yuki:{env}:...}. TTL and value semantics belong to the owning module.
 */
public final class RedisKeys {

    private final String prefix;

    private RedisKeys(String environment) {
        this.prefix = "yuki:" + segment(environment, "environment") + ":";
    }

    public static RedisKeys of(String environment) {
        return new RedisKeys(environment);
    }

    public String prefix() {
        return prefix;
    }

    public String wsTicket(String ticket) {
        return prefix + "ws:ticket:" + segment(ticket, "ticket");
    }

    public String wsUserChannel(UUID userId) {
        return prefix + "ws:user:" + requireId(userId, "userId");
    }

    public String runCancelFlag(UUID runId) {
        return prefix + "cancel:run:" + requireId(runId, "runId");
    }

    public String dispatchDedup(UUID eventId) {
        return prefix + "dedup:dispatch:" + requireId(eventId, "eventId");
    }

    public String pushDedup(UUID eventId) {
        return prefix + "dedup:push:" + requireId(eventId, "eventId");
    }

    public String riskPolicyChannel() {
        return prefix + "policy:risk";
    }

    public String cacheInvalidateChannel() {
        return prefix + "cache:invalidate";
    }

    public String rpmRateLimit(String scope, String id) {
        return prefix + "rl:rpm:" + segment(scope, "scope") + ":" + segment(id, "id");
    }

    public String tpmRateLimit(String scope, String id) {
        return prefix + "rl:tpm:" + segment(scope, "scope") + ":" + segment(id, "id");
    }

    public String embeddingCache(String sha256) {
        return prefix + "embed:cache:" + segment(sha256, "sha256");
    }

    public String browserTicket(String token) {
        return prefix + "browser:ticket:" + segment(token, "token");
    }

    public String browserAssistantTickets(UUID assistantId) {
        return prefix + "browser:assistant_tickets:" + requireId(assistantId, "assistantId");
    }

    public String browserEvictChannel() {
        return prefix + "browser:evict";
    }

    public String browserLock(UUID assistantId) {
        return prefix + "browser:lock:" + requireId(assistantId, "assistantId");
    }

    public String browserTakeoverLock(UUID assistantId) {
        return prefix + "browser:takeover_lock:" + requireId(assistantId, "assistantId");
    }

    public String ephemeralMedia(UUID userId, UUID mediaId) {
        return prefix + "inspect:media:" + requireId(userId, "userId") + ":" + requireId(mediaId, "mediaId");
    }

    public String adminMfaAttempts(String tokenSha256) {
        return prefix + "auth:admin_mfa:attempts:" + segment(tokenSha256, "tokenSha256");
    }

    public String adminMfaConsumed(String tokenSha256) {
        return prefix + "auth:admin_mfa:consumed:" + segment(tokenSha256, "tokenSha256");
    }

    private static String segment(String value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        if (trimmed.indexOf(':') >= 0 || trimmed.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException(name + " must not contain ':' or whitespace");
        }
        return trimmed;
    }

    private static String requireId(UUID id, String name) {
        if (id == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        return id.toString();
    }
}
