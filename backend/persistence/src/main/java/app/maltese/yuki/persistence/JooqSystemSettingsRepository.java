package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.SystemSettings.SYSTEM_SETTINGS;

public final class JooqSystemSettingsRepository implements SystemSettingsRepository {

    private static final Logger log = LoggerFactory.getLogger(JooqSystemSettingsRepository.class);

    private final DSLContext dsl;
    private final ObjectMapper mapper;

    public JooqSystemSettingsRepository(DSLContext dsl) {
        this(dsl, new ObjectMapper());
    }

    public JooqSystemSettingsRepository(DSLContext dsl, ObjectMapper mapper) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    @Override
    public Map<String, String> loadRaw() {
        Map<String, String> out = new LinkedHashMap<>();
        dsl.select(SYSTEM_SETTINGS.KEY, SYSTEM_SETTINGS.VALUE_JSON)
                .from(SYSTEM_SETTINGS)
                .orderBy(SYSTEM_SETTINGS.KEY.asc())
                .fetch()
                .forEach(r -> {
                    JSONB v = r.get(SYSTEM_SETTINGS.VALUE_JSON);
                    out.put(r.get(SYSTEM_SETTINGS.KEY), v == null ? "null" : v.data());
                });
        return out;
    }

    @Override
    public SystemSettings load() {
        Map<String, String> raw = loadRaw();
        SystemSettings d = SystemSettings.DEFAULTS;
        return new SystemSettings(
                readString(raw, "defaultModel", d.defaultModel()),
                readString(raw, "defaultReasoningEffort", d.defaultReasoningEffort()),
                readString(raw, "reviewerModel", d.reviewerModel()),
                readString(raw, "reviewerReasoningEffort", d.reviewerReasoningEffort()),
                readString(raw, "compactModel", d.compactModel()),
                readString(raw, "compactReasoningEffort", d.compactReasoningEffort()),
                readString(raw, "embeddingModel", d.embeddingModel()),
                readInt(raw, "maxInputTokens", d.maxInputTokens()),
                readInt(raw, "maxOutputTokens", d.maxOutputTokens()),
                readDouble(raw, "compactRatio", d.compactRatio()),
                readInt(raw, "softStepWarn", d.softStepWarn()),
                readInt(raw, "hardStepGrace", d.hardStepGrace()),
                readInt(raw, "coalesceMs", d.coalesceMs()));
    }

    @Override
    public SystemSettings upsert(Map<String, String> jsonValuesByKey, UUID updatedBy) {
        if (jsonValuesByKey != null && !jsonValuesByKey.isEmpty()) {
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            dsl.transaction(cfg -> {
                DSLContext tx = cfg.dsl();
                for (Map.Entry<String, String> entry : jsonValuesByKey.entrySet()) {
                    String key = entry.getKey();
                    if (key == null || key.isBlank()) {
                        continue;
                    }
                    String json = (entry.getValue() == null || entry.getValue().isBlank()) ? "null" : entry.getValue();
                    tx.insertInto(SYSTEM_SETTINGS)
                            .set(SYSTEM_SETTINGS.KEY, key.trim())
                            .set(SYSTEM_SETTINGS.VALUE_JSON, JSONB.jsonb(json))
                            .set(SYSTEM_SETTINGS.UPDATED_BY, updatedBy)
                            .set(SYSTEM_SETTINGS.UPDATED_AT, now)
                            .onConflict(SYSTEM_SETTINGS.KEY)
                            .doUpdate()
                            .set(SYSTEM_SETTINGS.VALUE_JSON, JSONB.jsonb(json))
                            .set(SYSTEM_SETTINGS.UPDATED_BY, updatedBy)
                            .set(SYSTEM_SETTINGS.UPDATED_AT, now)
                            .execute();
                }
            });
        }
        return load();
    }

    private String readString(Map<String, String> raw, String key, String fallback) {
        String val = raw.get(key);
        if (val == null || val.isBlank()) {
            return fallback;
        }
        try {
            JsonNode node = mapper.readTree(val);
            if (node != null && node.isString() && !node.asString().isBlank()) {
                return node.asString().trim();
            }
        } catch (RuntimeException ex) {
            log.warn("Invalid string system_settings value for key '{}', falling back to default: {}", key, ex.getMessage());
        }
        return fallback;
    }

    private int readInt(Map<String, String> raw, String key, int fallback) {
        String val = raw.get(key);
        if (val == null || val.isBlank()) {
            return fallback;
        }
        try {
            JsonNode node = mapper.readTree(val);
            if (node != null && node.isNumber()) {
                return node.asInt();
            }
        } catch (RuntimeException ex) {
            log.warn("Invalid int system_settings value for key '{}', falling back to default: {}", key, ex.getMessage());
        }
        return fallback;
    }

    private double readDouble(Map<String, String> raw, String key, double fallback) {
        String val = raw.get(key);
        if (val == null || val.isBlank()) {
            return fallback;
        }
        try {
            JsonNode node = mapper.readTree(val);
            if (node != null && node.isNumber()) {
                return node.asDouble();
            }
        } catch (RuntimeException ex) {
            log.warn("Invalid double system_settings value for key '{}', falling back to default: {}", key, ex.getMessage());
        }
        return fallback;
    }
}
