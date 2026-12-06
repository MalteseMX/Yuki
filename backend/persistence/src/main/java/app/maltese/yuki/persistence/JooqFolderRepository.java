package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.conversation.Folder;
import app.maltese.yuki.domain.conversation.FolderRepository;
import app.maltese.yuki.domain.conversation.NewFolder;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.FoldersRecord;
import org.jooq.DSLContext;
import org.jooq.UpdateSetMoreStep;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.Folders.FOLDERS;

public final class JooqFolderRepository implements FolderRepository {

    private final DSLContext dsl;

    public JooqFolderRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public Folder create(NewFolder folder) {
        DomainPreconditions.requireNonNull(folder, "folder");
        FoldersRecord record = dsl.insertInto(FOLDERS)
                .set(FOLDERS.USER_ID, folder.userId())
                .set(FOLDERS.NAME, folder.name().trim())
                .set(FOLDERS.ICON, folder.icon())
                .set(FOLDERS.SORT_ORDER, folder.sortOrder())
                .returning()
                .fetchSingle();
        return map(record);
    }

    @Override
    public Optional<Folder> findById(UUID userId, UUID folderId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(folderId, "folderId");
        return dsl.selectFrom(FOLDERS)
                .where(FOLDERS.USER_ID.eq(userId)
                        .and(FOLDERS.ID.eq(folderId))
                        .and(FOLDERS.DELETED_AT.isNull()))
                .fetchOptional(JooqFolderRepository::map);
    }

    @Override
    public List<Folder> listByUser(UUID userId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        return dsl.selectFrom(FOLDERS)
                .where(FOLDERS.USER_ID.eq(userId).and(FOLDERS.DELETED_AT.isNull()))
                .orderBy(FOLDERS.SORT_ORDER.asc(), FOLDERS.CREATED_AT.asc())
                .fetch(JooqFolderRepository::map);
    }

    @Override
    public Optional<Folder> update(UUID userId, UUID folderId, String name, String icon, Integer sortOrder) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(folderId, "folderId");
        UpdateSetMoreStep<FoldersRecord> step = dsl.update(FOLDERS)
                .set(FOLDERS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC));
        if (name != null && !name.isBlank()) {
            step = step.set(FOLDERS.NAME, name.trim());
        }
        if (icon != null) {
            step = step.set(FOLDERS.ICON, icon);
        }
        if (sortOrder != null) {
            step = step.set(FOLDERS.SORT_ORDER, sortOrder);
        }
        return step.where(FOLDERS.USER_ID.eq(userId)
                        .and(FOLDERS.ID.eq(folderId))
                        .and(FOLDERS.DELETED_AT.isNull()))
                .returning()
                .fetchOptional(JooqFolderRepository::map);
    }

    @Override
    public boolean softDelete(UUID userId, UUID folderId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(folderId, "folderId");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        int updated = dsl.update(FOLDERS)
                .set(FOLDERS.DELETED_AT, now)
                .set(FOLDERS.UPDATED_AT, now)
                .where(FOLDERS.USER_ID.eq(userId)
                        .and(FOLDERS.ID.eq(folderId))
                        .and(FOLDERS.DELETED_AT.isNull()))
                .execute();
        return updated > 0;
    }

    private static Folder map(FoldersRecord r) {
        return new Folder(
                r.getId(),
                r.getUserId(),
                r.getName(),
                r.getIcon(),
                r.getSortOrder(),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
