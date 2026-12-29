package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.browser.BrowserTakeover;
import app.maltese.yuki.domain.browser.BrowserTakeoverRepository;
import app.maltese.yuki.domain.browser.BrowserTakeoverStatus;
import app.maltese.yuki.domain.browser.NewBrowserTakeover;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

public final class JooqBrowserTakeoverRepository implements BrowserTakeoverRepository {

    private static final Table<Record> TABLE = DSL.table(DSL.name("browser_takeovers"));
    private static final Field<UUID> ID = DSL.field(DSL.name("id"), SQLDataType.UUID);
    private static final Field<UUID> USER_ID = DSL.field(DSL.name("user_id"), SQLDataType.UUID);
    private static final Field<UUID> ASSISTANT_ID = DSL.field(DSL.name("assistant_id"), SQLDataType.UUID);
    private static final Field<UUID> RUN_ID = DSL.field(DSL.name("run_id"), SQLDataType.UUID);
    private static final Field<UUID> TOOL_CALL_ID = DSL.field(DSL.name("tool_call_id"), SQLDataType.UUID);
    private static final Field<String> REASON = DSL.field(DSL.name("reason"), SQLDataType.CLOB);
    private static final Field<String> INSTRUCTIONS = DSL.field(DSL.name("instructions"), SQLDataType.CLOB);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), SQLDataType.CLOB);
    private static final Field<String> RESOLUTION_NOTE = DSL.field(DSL.name("resolution_note"), SQLDataType.CLOB);
    private static final Field<OffsetDateTime> EXPIRES_AT = DSL.field(DSL.name("expires_at"), SQLDataType.TIMESTAMPWITHTIMEZONE(6));
    private static final Field<OffsetDateTime> RESOLVED_AT = DSL.field(DSL.name("resolved_at"), SQLDataType.TIMESTAMPWITHTIMEZONE(6));
    private static final Field<OffsetDateTime> CREATED_AT = DSL.field(DSL.name("created_at"), SQLDataType.TIMESTAMPWITHTIMEZONE(6));

    private final DSLContext dsl;

    public JooqBrowserTakeoverRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public BrowserTakeover create(NewBrowserTakeover takeover) {
        DomainPreconditions.requireNonNull(takeover, "takeover");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Record rec = dsl.insertInto(TABLE)
                .set(ID, takeover.id())
                .set(USER_ID, takeover.userId())
                .set(ASSISTANT_ID, takeover.assistantId())
                .set(RUN_ID, takeover.runId())
                .set(TOOL_CALL_ID, takeover.toolCallId())
                .set(REASON, takeover.reason())
                .set(INSTRUCTIONS, takeover.instructions())
                .set(STATUS, JooqSupport.wire(BrowserTakeoverStatus.PENDING))
                .set(RESOLUTION_NOTE, "")
                .set(EXPIRES_AT, JooqSupport.toOffsetDateTime(takeover.expiresAt()))
                .set(CREATED_AT, now)
                .returning(ID, USER_ID, ASSISTANT_ID, RUN_ID, TOOL_CALL_ID, REASON, INSTRUCTIONS,
                        STATUS, RESOLUTION_NOTE, EXPIRES_AT, RESOLVED_AT, CREATED_AT)
                .fetchSingle();
        return map(rec);
    }

    @Override
    public Optional<BrowserTakeover> findById(UUID userId, UUID takeoverId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(takeoverId, "takeoverId");
        return dsl.select(ID, USER_ID, ASSISTANT_ID, RUN_ID, TOOL_CALL_ID, REASON, INSTRUCTIONS,
                        STATUS, RESOLUTION_NOTE, EXPIRES_AT, RESOLVED_AT, CREATED_AT)
                .from(TABLE)
                .where(USER_ID.eq(userId).and(ID.eq(takeoverId)))
                .fetchOptional(JooqBrowserTakeoverRepository::map);
    }

    @Override
    public Optional<BrowserTakeover> findLatestPending(UUID userId, UUID assistantId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        return dsl.select(ID, USER_ID, ASSISTANT_ID, RUN_ID, TOOL_CALL_ID, REASON, INSTRUCTIONS,
                        STATUS, RESOLUTION_NOTE, EXPIRES_AT, RESOLVED_AT, CREATED_AT)
                .from(TABLE)
                .where(USER_ID.eq(userId)
                        .and(ASSISTANT_ID.eq(assistantId))
                        .and(STATUS.eq(JooqSupport.wire(BrowserTakeoverStatus.PENDING))))
                .orderBy(CREATED_AT.desc())
                .limit(1)
                .fetchOptional(JooqBrowserTakeoverRepository::map);
    }

    @Override
    public Optional<BrowserTakeover> resolve(
            UUID userId,
            UUID takeoverId,
            BrowserTakeoverStatus status,
            String resolutionNote,
            Instant resolvedAt) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(takeoverId, "takeoverId");
        DomainPreconditions.requireNonNull(status, "status");
        OffsetDateTime ts = JooqSupport.toOffsetDateTime(resolvedAt == null ? Instant.now() : resolvedAt);
        return dsl.update(TABLE)
                .set(STATUS, JooqSupport.wire(status))
                .set(RESOLUTION_NOTE, resolutionNote == null ? "" : resolutionNote.trim())
                .set(RESOLVED_AT, ts)
                .where(USER_ID.eq(userId)
                        .and(ID.eq(takeoverId))
                        .and(STATUS.eq(JooqSupport.wire(BrowserTakeoverStatus.PENDING))))
                .returning(ID, USER_ID, ASSISTANT_ID, RUN_ID, TOOL_CALL_ID, REASON, INSTRUCTIONS,
                        STATUS, RESOLUTION_NOTE, EXPIRES_AT, RESOLVED_AT, CREATED_AT)
                .fetchOptional(JooqBrowserTakeoverRepository::map);
    }

    private static BrowserTakeover map(Record r) {
        return new BrowserTakeover(
                r.get(ID),
                r.get(USER_ID),
                r.get(ASSISTANT_ID),
                r.get(RUN_ID),
                r.get(TOOL_CALL_ID),
                r.get(REASON),
                r.get(INSTRUCTIONS),
                JooqSupport.wire(BrowserTakeoverStatus.class, r.get(STATUS)),
                r.get(RESOLUTION_NOTE),
                JooqSupport.toInstant(r.get(EXPIRES_AT)),
                JooqSupport.toInstant(r.get(RESOLVED_AT)),
                JooqSupport.toInstant(r.get(CREATED_AT)));
    }
}
