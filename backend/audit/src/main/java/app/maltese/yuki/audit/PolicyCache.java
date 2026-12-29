package app.maltese.yuki.audit;

import app.maltese.yuki.domain.audit.RiskPolicy;
import app.maltese.yuki.domain.audit.RiskPolicyRepository;
import app.maltese.yuki.domain.tool.ToolAvcEvaluator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.regex.Pattern;

/**
 * In-memory Access Vector Cache (AVC) backed by {@link ReentrantReadWriteLock} for concurrent
 * high-throughput static tool policy evaluation, hot-reloaded via Redis Pub/Sub
 * ({@code yuki:{env}:policy:risk}).
 */
public final class PolicyCache implements ToolAvcEvaluator {

    private static final Logger log = LoggerFactory.getLogger(PolicyCache.class);

    public static final String DEFAULT_POLICY_JSON = """
            {
              "rules": [
                {
                  "id": "builtin-block-destructive-shell",
                  "action": "DENY",
                  "toolPattern": ".*",
                  "argsPattern": "(?i)(rm\\\\s+-rf\\\\s+/|mkfs\\\\.|dd\\\\s+if=/dev/zero)",
                  "reason": "Destructive system command blocked by built-in policy"
                },
                {
                  "id": "builtin-user-approve-account-deletion",
                  "action": "REQUIRE_USER_APPROVAL",
                  "toolPattern": ".*",
                  "argsPattern": "(?i)(delete|deactivate|close|terminate|cancel)[\\\\s_-]*(my|user)?[\\\\s_-]*(account|membership|subscription)",
                  "reason": "Irreversible account or subscription mutation requires explicit user confirmation"
                },
                {
                  "id": "builtin-review-high-call-burst",
                  "action": "REQUIRE_REVIEW",
                  "toolPattern": ".*",
                  "minCallsInRun": 25,
                  "reason": "High tool call count in single run requires safety review"
                }
              ]
            }
            """;

    private record CompiledRule(
            String id,
            Action action,
            Pattern toolPattern,
            Pattern argsPattern,
            int minCallsInRun,
            String reason
    ) {
        boolean matches(String toolName, String argumentsJson, int callsInRun) {
            if (minCallsInRun > 0 && callsInRun < minCallsInRun) {
                return false;
            }
            if (toolPattern != null && !toolPattern.matcher(toolName).matches()) {
                return false;
            }
            if (argsPattern != null && !argsPattern.matcher(argumentsJson).find()) {
                return false;
            }
            return true;
        }
    }

    private record Snapshot(long version, String specJson, List<CompiledRule> rules) {
    }

    private final RiskPolicyRepository repository;
    private final ObjectMapper mapper;
    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();
    private Snapshot current;

    public PolicyCache(RiskPolicyRepository repository, ObjectMapper mapper) {
        this.repository = repository;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.current = compileSnapshot(0L, DEFAULT_POLICY_JSON);
        if (repository != null) {
            reloadFromRepository();
        }
    }

    public PolicyCache(long version, String specJson, ObjectMapper mapper) {
        this.repository = null;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.current = compileSnapshot(version, specJson);
    }

    @Override
    public Decision evaluate(String userId, String toolName, String argumentsJson, int callsInRun) {
        String safeTool = toolName == null ? "" : toolName;
        String safeArgs = argumentsJson == null ? "{}" : argumentsJson;

        rwLock.readLock().lock();
        try {
            Snapshot snap = current;
            for (CompiledRule rule : snap.rules()) {
                if (rule.matches(safeTool, safeArgs, callsInRun)) {
                    return new Decision(rule.action(), rule.id(), rule.reason(), snap.version());
                }
            }
            return new Decision(Action.ALLOW, "default-allow", "", snap.version());
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public boolean reloadFromRepository() {
        if (repository == null) {
            return false;
        }
        try {
            Optional<RiskPolicy> activeOpt = repository.findActive();
            if (activeOpt.isEmpty()) {
                return false;
            }
            RiskPolicy active = activeOpt.get();
            applySnapshot(active.version(), active.specJson());
            return true;
        } catch (Exception ex) {
            log.warn("Failed to reload risk policy from repository; keeping version {}",
                    currentVersion(), ex);
            return false;
        }
    }

    public void applySnapshot(long version, String specJson) {
        Snapshot compiled = compileSnapshot(version, specJson);
        rwLock.writeLock().lock();
        try {
            if (version >= current.version() || current.version() == 0L) {
                current = compiled;
                log.info("PolicyCache switched to risk policy version {} ({} rules)",
                        compiled.version(), compiled.rules().size());
            }
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    public long currentVersion() {
        rwLock.readLock().lock();
        try {
            return current.version();
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public String currentSpecJson() {
        rwLock.readLock().lock();
        try {
            return current.specJson();
        } finally {
            rwLock.readLock().unlock();
        }
    }

    private Snapshot compileSnapshot(long version, String specJson) {
        String raw = (specJson == null || specJson.isBlank()) ? "{\"rules\":[]}" : specJson;
        JsonNode root = mapper.readTree(raw);
        JsonNode rulesNode = root.get("rules");
        List<CompiledRule> compiled = new ArrayList<>();
        if (rulesNode != null && rulesNode.isArray()) {
            int idx = 0;
            for (JsonNode r : rulesNode) {
                idx++;
                String id = text(r, "id", "rule-" + idx);
                String actionRaw = text(r, "action", "ALLOW").trim().toUpperCase();
                Action action = Action.valueOf(actionRaw);
                String toolPatRaw = text(r, "toolPattern", ".*");
                String argsPatRaw = text(r, "argsPattern", "");
                int minCalls = r.has("minCallsInRun") && r.get("minCallsInRun").isNumber()
                        ? r.get("minCallsInRun").asInt()
                        : 0;
                String reason = text(r, "reason", "");

                Pattern toolPat = toolPatRaw.isBlank() ? null : Pattern.compile(toolPatRaw);
                Pattern argsPat = argsPatRaw.isBlank() ? null : Pattern.compile(argsPatRaw);
                compiled.add(new CompiledRule(id, action, toolPat, argsPat, minCalls, reason));
            }
        }
        return new Snapshot(version, raw, List.copyOf(compiled));
    }

    private static String text(JsonNode node, String field, String fallback) {
        JsonNode child = node.get(field);
        return (child == null || child.isNull()) ? fallback : child.asString();
    }
}
