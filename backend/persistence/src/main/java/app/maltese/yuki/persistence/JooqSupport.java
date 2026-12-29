package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;
import org.jooq.JSONB;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

final class JooqSupport {

    private JooqSupport() {
    }

    static Instant toInstant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    static OffsetDateTime toOffsetDateTime(Instant value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    static <E extends Enum<E> & WireEnum> E wire(Class<E> type, String value) {
        return WireEnums.fromWire(type, value);
    }

    static String wire(WireEnum value) {
        return value.wireValue();
    }

    static JSONB toJsonb(RawJson json) {
        return json == null ? JSONB.valueOf("{}") : JSONB.valueOf(json.raw());
    }

    static JSONB toJsonb(String rawJson, String fallback) {
        if (rawJson == null || rawJson.isBlank()) {
            return JSONB.valueOf(fallback);
        }
        return JSONB.valueOf(rawJson);
    }

    static RawJson fromJsonb(JSONB json, RawJson fallback) {
        if (json == null || json.data() == null || json.data().isBlank()) {
            return fallback;
        }
        return new RawJson(json.data());
    }

    static String escapeLike(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        return raw.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    static String containsPattern(String raw) {
        return "%" + escapeLike(raw == null ? "" : raw.trim()) + "%";
    }
}
