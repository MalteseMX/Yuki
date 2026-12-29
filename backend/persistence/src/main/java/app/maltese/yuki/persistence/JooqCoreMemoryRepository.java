package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.CoreMemoryEntry;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.CoreMemoryRevision;
import app.maltese.yuki.domain.memory.CoreMemorySection;
import app.maltese.yuki.domain.memory.CoreMemoryTree;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.CoreMemoryEntriesRecord;
import app.maltese.yuki.persistence.jooq.tables.records.CoreMemoryRevisionsRecord;
import app.maltese.yuki.persistence.jooq.tables.records.CoreMemorySectionsRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.Assistants.ASSISTANTS;
import static app.maltese.yuki.persistence.jooq.tables.CoreMemoryEntries.CORE_MEMORY_ENTRIES;
import static app.maltese.yuki.persistence.jooq.tables.CoreMemoryRevisions.CORE_MEMORY_REVISIONS;
import static app.maltese.yuki.persistence.jooq.tables.CoreMemorySections.CORE_MEMORY_SECTIONS;

public final class JooqCoreMemoryRepository implements CoreMemoryRepository {

    private final DSLContext dsl;

    public JooqCoreMemoryRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public CoreMemoryTree loadTree(UUID userId, UUID assistantId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");

        Long latestRev = dsl.select(ASSISTANTS.CORE_MEMORY_REV)
                .from(ASSISTANTS)
                .where(ASSISTANTS.USER_ID.eq(userId)
                        .and(ASSISTANTS.ID.eq(assistantId))
                        .and(ASSISTANTS.DELETED_AT.isNull()))
                .fetchOne(0, Long.class);

        List<CoreMemorySectionsRecord> sectionRecs = dsl.selectFrom(CORE_MEMORY_SECTIONS)
                .where(CORE_MEMORY_SECTIONS.USER_ID.eq(userId)
                        .and(CORE_MEMORY_SECTIONS.ASSISTANT_ID.eq(assistantId)))
                .orderBy(CORE_MEMORY_SECTIONS.SORT_ORDER.asc(), CORE_MEMORY_SECTIONS.CREATED_AT.asc())
                .fetch();

        List<CoreMemoryEntriesRecord> entryRecs = dsl.selectFrom(CORE_MEMORY_ENTRIES)
                .where(CORE_MEMORY_ENTRIES.USER_ID.eq(userId)
                        .and(CORE_MEMORY_ENTRIES.ASSISTANT_ID.eq(assistantId))
                        .and(CORE_MEMORY_ENTRIES.DELETED_AT.isNull()))
                .orderBy(CORE_MEMORY_ENTRIES.ENTRY_KEY.asc())
                .fetch();

        Map<UUID, List<CoreMemoryEntry>> entriesBySection = new LinkedHashMap<>();
        for (CoreMemoryEntriesRecord e : entryRecs) {
            entriesBySection.computeIfAbsent(e.getSectionId(), k -> new ArrayList<>()).add(mapEntry(e));
        }

        List<CoreMemorySection> sections = new ArrayList<>(sectionRecs.size());
        for (CoreMemorySectionsRecord s : sectionRecs) {
            sections.add(new CoreMemorySection(
                    s.getId(),
                    s.getUserId(),
                    s.getAssistantId(),
                    s.getSlug(),
                    s.getTitle(),
                    s.getDescription(),
                    s.getSortOrder(),
                    entriesBySection.getOrDefault(s.getId(), List.of()),
                    JooqSupport.toInstant(s.getCreatedAt())));
        }
        return new CoreMemoryTree(assistantId, latestRev == null ? 0L : latestRev, sections);
    }

    @Override
    public List<CoreMemoryRevision> listRevisionsAfter(UUID userId, UUID assistantId, long sinceRev) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        return dsl.selectFrom(CORE_MEMORY_REVISIONS)
                .where(CORE_MEMORY_REVISIONS.USER_ID.eq(userId)
                        .and(CORE_MEMORY_REVISIONS.ASSISTANT_ID.eq(assistantId))
                        .and(CORE_MEMORY_REVISIONS.REV.gt(Math.max(0L, sinceRev))))
                .orderBy(CORE_MEMORY_REVISIONS.REV.asc())
                .fetch(JooqCoreMemoryRepository::mapRevision);
    }

    @Override
    public CoreMemoryEntry upsertEntry(
            UUID userId,
            UUID assistantId,
            String sectionSlug,
            String sectionTitle,
            String entryKey,
            String content,
            CoreMemoryAuthor author,
            UUID sourceRunId,
            Integer sourceStepNo) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        String slug = normalizeSlug(sectionSlug);
        String key = DomainPreconditions.requireNonBlank(entryKey, "entryKey").trim();
        String safeContent = content == null ? "" : content.trim();
        String title = (sectionTitle == null || sectionTitle.isBlank()) ? defaultTitle(slug) : sectionTitle.trim();
        DomainPreconditions.requireNonNull(author, "author");

        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

            CoreMemorySectionsRecord section = tx.selectFrom(CORE_MEMORY_SECTIONS)
                    .where(CORE_MEMORY_SECTIONS.USER_ID.eq(userId)
                            .and(CORE_MEMORY_SECTIONS.ASSISTANT_ID.eq(assistantId))
                            .and(CORE_MEMORY_SECTIONS.SLUG.eq(slug)))
                    .fetchOne();
            if (section == null) {
                section = tx.insertInto(CORE_MEMORY_SECTIONS)
                        .set(CORE_MEMORY_SECTIONS.ID, UuidV7.next())
                        .set(CORE_MEMORY_SECTIONS.USER_ID, userId)
                        .set(CORE_MEMORY_SECTIONS.ASSISTANT_ID, assistantId)
                        .set(CORE_MEMORY_SECTIONS.SLUG, slug)
                        .set(CORE_MEMORY_SECTIONS.TITLE, title)
                        .set(CORE_MEMORY_SECTIONS.DESCRIPTION, "")
                        .set(CORE_MEMORY_SECTIONS.SORT_ORDER, 0)
                        .onConflict(CORE_MEMORY_SECTIONS.ASSISTANT_ID, CORE_MEMORY_SECTIONS.SLUG)
                        .doUpdate()
                        .set(CORE_MEMORY_SECTIONS.TITLE, title)
                        .returning()
                        .fetchSingle();
                if (!section.getUserId().equals(userId)) {
                    throw new IllegalStateException("Core memory section belongs to another user");
                }
            }

            CoreMemoryRevisionsRecord revRec = tx.insertInto(CORE_MEMORY_REVISIONS)
                    .set(CORE_MEMORY_REVISIONS.USER_ID, userId)
                    .set(CORE_MEMORY_REVISIONS.ASSISTANT_ID, assistantId)
                    .set(CORE_MEMORY_REVISIONS.SECTION_SLUG, slug)
                    .set(CORE_MEMORY_REVISIONS.ENTRY_KEY, key)
                    .set(CORE_MEMORY_REVISIONS.OP, "upsert")
                    .set(CORE_MEMORY_REVISIONS.VALUE_AFTER, safeContent)
                    .set(CORE_MEMORY_REVISIONS.SOURCE_RUN_ID, sourceRunId)
                    .set(CORE_MEMORY_REVISIONS.SOURCE_STEP_NO, sourceStepNo)
                    .set(CORE_MEMORY_REVISIONS.UPDATED_BY, JooqSupport.wire(author))
                    .returning()
                    .fetchSingle();
            long newRev = revRec.getRev();

            // Atomic upsert against partial unique index idx_core_memory_entries_active_key
            // (section_id, entry_key) WHERE deleted_at IS NULL to prevent concurrent virtual-thread races.
            CoreMemoryEntriesRecord saved = tx.insertInto(CORE_MEMORY_ENTRIES)
                    .set(CORE_MEMORY_ENTRIES.ID, UuidV7.next())
                    .set(CORE_MEMORY_ENTRIES.USER_ID, userId)
                    .set(CORE_MEMORY_ENTRIES.ASSISTANT_ID, assistantId)
                    .set(CORE_MEMORY_ENTRIES.SECTION_ID, section.getId())
                    .set(CORE_MEMORY_ENTRIES.ENTRY_KEY, key)
                    .set(CORE_MEMORY_ENTRIES.CONTENT, safeContent)
                    .set(CORE_MEMORY_ENTRIES.REV, newRev)
                    .set(CORE_MEMORY_ENTRIES.UPDATED_BY, JooqSupport.wire(author))
                    .set(CORE_MEMORY_ENTRIES.UPDATED_AT, now)
                    .onConflict(CORE_MEMORY_ENTRIES.SECTION_ID, CORE_MEMORY_ENTRIES.ENTRY_KEY)
                    .where(CORE_MEMORY_ENTRIES.DELETED_AT.isNull())
                    .doUpdate()
                    .set(CORE_MEMORY_ENTRIES.CONTENT, safeContent)
                    .set(CORE_MEMORY_ENTRIES.REV, newRev)
                    .set(CORE_MEMORY_ENTRIES.UPDATED_BY, JooqSupport.wire(author))
                    .set(CORE_MEMORY_ENTRIES.UPDATED_AT, now)
                    .returning()
                    .fetchSingle();

            tx.update(ASSISTANTS)
                    .set(ASSISTANTS.CORE_MEMORY_REV, DSL.greatest(ASSISTANTS.CORE_MEMORY_REV, DSL.inline(newRev)))
                    .set(ASSISTANTS.UPDATED_AT, now)
                    .where(ASSISTANTS.ID.eq(assistantId)
                            .and(ASSISTANTS.USER_ID.eq(userId)))
                    .execute();

            return mapEntry(saved);
        });
    }

    @Override
    public Optional<CoreMemoryRevision> deleteEntryByKey(
            UUID userId,
            UUID assistantId,
            String sectionSlug,
            String entryKey,
            CoreMemoryAuthor author,
            UUID sourceRunId,
            Integer sourceStepNo) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        String slug = normalizeSlug(sectionSlug);
        String key = DomainPreconditions.requireNonBlank(entryKey, "entryKey").trim();
        DomainPreconditions.requireNonNull(author, "author");

        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            CoreMemorySectionsRecord section = tx.selectFrom(CORE_MEMORY_SECTIONS)
                    .where(CORE_MEMORY_SECTIONS.USER_ID.eq(userId)
                            .and(CORE_MEMORY_SECTIONS.ASSISTANT_ID.eq(assistantId))
                            .and(CORE_MEMORY_SECTIONS.SLUG.eq(slug)))
                    .fetchOne();
            if (section == null) {
                return Optional.empty();
            }
            CoreMemoryEntriesRecord entry = tx.selectFrom(CORE_MEMORY_ENTRIES)
                    .where(CORE_MEMORY_ENTRIES.SECTION_ID.eq(section.getId())
                            .and(CORE_MEMORY_ENTRIES.ENTRY_KEY.eq(key))
                            .and(CORE_MEMORY_ENTRIES.DELETED_AT.isNull()))
                    .fetchOne();
            if (entry == null) {
                return Optional.empty();
            }
            return Optional.of(softDeleteEntry(tx, userId, assistantId, slug, entry, author, sourceRunId, sourceStepNo));
        });
    }

    @Override
    public Optional<CoreMemoryRevision> deleteEntryById(
            UUID userId,
            UUID assistantId,
            UUID entryId,
            CoreMemoryAuthor author) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNull(entryId, "entryId");
        DomainPreconditions.requireNonNull(author, "author");

        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            CoreMemoryEntriesRecord entry = tx.selectFrom(CORE_MEMORY_ENTRIES)
                    .where(CORE_MEMORY_ENTRIES.ID.eq(entryId)
                            .and(CORE_MEMORY_ENTRIES.USER_ID.eq(userId))
                            .and(CORE_MEMORY_ENTRIES.ASSISTANT_ID.eq(assistantId))
                            .and(CORE_MEMORY_ENTRIES.DELETED_AT.isNull()))
                    .fetchOne();
            if (entry == null) {
                return Optional.empty();
            }
            String slug = tx.select(CORE_MEMORY_SECTIONS.SLUG)
                    .from(CORE_MEMORY_SECTIONS)
                    .where(CORE_MEMORY_SECTIONS.ID.eq(entry.getSectionId()))
                    .fetchOne(0, String.class);
            return Optional.of(softDeleteEntry(
                    tx, userId, assistantId, slug == null ? "general" : slug, entry, author, null, null));
        });
    }

    private static CoreMemoryRevision softDeleteEntry(
            DSLContext tx,
            UUID userId,
            UUID assistantId,
            String sectionSlug,
            CoreMemoryEntriesRecord entry,
            CoreMemoryAuthor author,
            UUID sourceRunId,
            Integer sourceStepNo) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        CoreMemoryRevisionsRecord revRec = tx.insertInto(CORE_MEMORY_REVISIONS)
                .set(CORE_MEMORY_REVISIONS.USER_ID, userId)
                .set(CORE_MEMORY_REVISIONS.ASSISTANT_ID, assistantId)
                .set(CORE_MEMORY_REVISIONS.SECTION_SLUG, sectionSlug)
                .set(CORE_MEMORY_REVISIONS.ENTRY_KEY, entry.getEntryKey())
                .set(CORE_MEMORY_REVISIONS.OP, "delete")
                .set(CORE_MEMORY_REVISIONS.VALUE_AFTER, "")
                .set(CORE_MEMORY_REVISIONS.SOURCE_RUN_ID, sourceRunId)
                .set(CORE_MEMORY_REVISIONS.SOURCE_STEP_NO, sourceStepNo)
                .set(CORE_MEMORY_REVISIONS.UPDATED_BY, JooqSupport.wire(author))
                .returning()
                .fetchSingle();

        tx.update(CORE_MEMORY_ENTRIES)
                .set(CORE_MEMORY_ENTRIES.DELETED_AT, now)
                .set(CORE_MEMORY_ENTRIES.REV, revRec.getRev())
                .set(CORE_MEMORY_ENTRIES.UPDATED_BY, JooqSupport.wire(author))
                .set(CORE_MEMORY_ENTRIES.UPDATED_AT, now)
                .where(CORE_MEMORY_ENTRIES.ID.eq(entry.getId()))
                .execute();

        tx.update(ASSISTANTS)
                .set(ASSISTANTS.CORE_MEMORY_REV, DSL.greatest(ASSISTANTS.CORE_MEMORY_REV, DSL.inline(revRec.getRev())))
                .set(ASSISTANTS.UPDATED_AT, now)
                .where(ASSISTANTS.ID.eq(assistantId))
                .execute();

        return mapRevision(revRec);
    }

    private static String normalizeSlug(String raw) {
        String s = DomainPreconditions.requireNonBlank(raw, "sectionSlug")
                .trim()
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_\\-]", "_");
        return s.isBlank() ? "general" : s;
    }

    private static String defaultTitle(String slug) {
        String spaced = slug.replace('_', ' ').replace('-', ' ').trim();
        if (spaced.isEmpty()) {
            return "General";
        }
        return Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    private static CoreMemoryEntry mapEntry(CoreMemoryEntriesRecord r) {
        return new CoreMemoryEntry(
                r.getId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getSectionId(),
                r.getEntryKey(),
                r.getContent(),
                r.getRev(),
                JooqSupport.wire(CoreMemoryAuthor.class, r.getUpdatedBy()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }

    private static CoreMemoryRevision mapRevision(CoreMemoryRevisionsRecord r) {
        return new CoreMemoryRevision(
                r.getRev(),
                r.getUserId(),
                r.getAssistantId(),
                r.getSectionSlug(),
                r.getEntryKey(),
                r.getOp(),
                r.getValueAfter(),
                r.getSourceRunId(),
                r.getSourceStepNo(),
                JooqSupport.wire(CoreMemoryAuthor.class, r.getUpdatedBy()),
                JooqSupport.toInstant(r.getCreatedAt()));
    }
}
