package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.memory.EpisodicMemory;
import app.maltese.yuki.domain.memory.EpisodicMemoryRepository;
import app.maltese.yuki.domain.memory.NewEpisodicMemory;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.EpisodicMemoriesRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.EpisodicMemories.EPISODIC_MEMORIES;

public final class JooqEpisodicMemoryRepository implements EpisodicMemoryRepository {

    private final DSLContext dsl;

    public JooqEpisodicMemoryRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public EpisodicMemory create(NewEpisodicMemory memory) {
        DomainPreconditions.requireNonNull(memory, "memory");
        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            if (memory.supersedesId() != null) {
                tx.update(EPISODIC_MEMORIES)
                        .set(EPISODIC_MEMORIES.INVALIDATED_AT, now)
                        .set(EPISODIC_MEMORIES.UPDATED_AT, now)
                        .where(EPISODIC_MEMORIES.ID.eq(memory.supersedesId())
                                .and(EPISODIC_MEMORIES.USER_ID.eq(memory.userId()))
                                .and(EPISODIC_MEMORIES.ASSISTANT_ID.eq(memory.assistantId()))
                                .and(EPISODIC_MEMORIES.INVALIDATED_AT.isNull()))
                        .execute();
            }
            String[] tagsArr = memory.tags().stream()
                    .filter(t -> t != null && !t.isBlank())
                    .map(String::trim)
                    .distinct()
                    .toArray(String[]::new);
            EpisodicMemoriesRecord rec = tx.insertInto(EPISODIC_MEMORIES)
                    .set(EPISODIC_MEMORIES.ID, UuidV7.next())
                    .set(EPISODIC_MEMORIES.USER_ID, memory.userId())
                    .set(EPISODIC_MEMORIES.ASSISTANT_ID, memory.assistantId())
                    .set(EPISODIC_MEMORIES.SOURCE_RUN_ID, memory.sourceRunId())
                    .set(EPISODIC_MEMORIES.CONTENT, memory.content().trim())
                    .set(EPISODIC_MEMORIES.TAGS, tagsArr)
                    .set(EPISODIC_MEMORIES.IMPORTANCE, (short) memory.importance())
                    .set(EPISODIC_MEMORIES.SUPERSEDES_ID, memory.supersedesId())
                    .returning()
                    .fetchSingle();
            return map(rec);
        });
    }

    @Override
    public Optional<EpisodicMemory> findById(UUID userId, UUID memoryId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(memoryId, "memoryId");
        return dsl.selectFrom(EPISODIC_MEMORIES)
                .where(EPISODIC_MEMORIES.USER_ID.eq(userId).and(EPISODIC_MEMORIES.ID.eq(memoryId)))
                .fetchOptional(JooqEpisodicMemoryRepository::map);
    }

    @Override
    public List<EpisodicMemory> listActive(UUID userId, UUID assistantId, int limit) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        int bounded = Math.max(1, Math.min(200, limit));
        return dsl.selectFrom(EPISODIC_MEMORIES)
                .where(EPISODIC_MEMORIES.USER_ID.eq(userId)
                        .and(EPISODIC_MEMORIES.ASSISTANT_ID.eq(assistantId))
                        .and(EPISODIC_MEMORIES.INVALIDATED_AT.isNull()))
                .orderBy(EPISODIC_MEMORIES.CREATED_AT.desc())
                .limit(bounded)
                .fetch(JooqEpisodicMemoryRepository::map);
    }

    @Override
    public List<String> listTopTags(UUID userId, UUID assistantId, int limit) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        int bounded = Math.max(1, Math.min(100, limit));
        return dsl.fetch(
                """
                SELECT tag
                FROM (
                    SELECT unnest(tags) AS tag
                    FROM episodic_memories
                    WHERE user_id = ? AND assistant_id = ? AND invalidated_at IS NULL
                ) t
                WHERE tag <> ''
                GROUP BY tag
                ORDER BY count(*) DESC, tag ASC
                LIMIT ?
                """,
                userId, assistantId, bounded
        ).getValues(0, String.class);
    }

    @Override
    public List<EpisodicMemory> searchActiveByText(UUID userId, UUID assistantId, String query, int limit) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        if (query == null || query.isBlank()) {
            return listActive(userId, assistantId, limit);
        }
        int bounded = Math.max(1, Math.min(100, limit));
        String pattern = "%" + query.trim() + "%";
        return dsl.selectFrom(EPISODIC_MEMORIES)
                .where(EPISODIC_MEMORIES.USER_ID.eq(userId)
                        .and(EPISODIC_MEMORIES.ASSISTANT_ID.eq(assistantId))
                        .and(EPISODIC_MEMORIES.INVALIDATED_AT.isNull())
                        .and(EPISODIC_MEMORIES.CONTENT.containsIgnoreCase(query.trim())
                                .or(DSL.condition("array_to_string(tags, ' ') ILIKE {0}", DSL.val(pattern)))))
                .orderBy(EPISODIC_MEMORIES.IMPORTANCE.desc(), EPISODIC_MEMORIES.CREATED_AT.desc())
                .limit(bounded)
                .fetch(JooqEpisodicMemoryRepository::map);
    }

    @Override
    public boolean invalidate(UUID userId, UUID memoryId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(memoryId, "memoryId");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        return dsl.update(EPISODIC_MEMORIES)
                .set(EPISODIC_MEMORIES.INVALIDATED_AT, now)
                .set(EPISODIC_MEMORIES.UPDATED_AT, now)
                .where(EPISODIC_MEMORIES.USER_ID.eq(userId)
                        .and(EPISODIC_MEMORIES.ID.eq(memoryId))
                        .and(EPISODIC_MEMORIES.INVALIDATED_AT.isNull()))
                .execute() > 0;
    }

    @Override
    public void withAssistantAdvisoryLock(UUID assistantId, Runnable action) {
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNull(action, "action");
        long lockKey = assistantId.getMostSignificantBits() ^ assistantId.getLeastSignificantBits();
        dsl.transaction(cfg -> {
            cfg.dsl().execute("SELECT pg_advisory_xact_lock(?)", lockKey);
            action.run();
        });
    }

    private static EpisodicMemory map(EpisodicMemoriesRecord r) {
        String[] rawTags = r.getTags();
        List<String> tags = rawTags == null ? List.of() : Arrays.asList(rawTags);
        return new EpisodicMemory(
                r.getId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getSourceRunId(),
                r.getContent(),
                tags,
                r.getImportance() == null ? 3 : r.getImportance(),
                r.getSupersedesId(),
                JooqSupport.toInstant(r.getInvalidatedAt()),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
