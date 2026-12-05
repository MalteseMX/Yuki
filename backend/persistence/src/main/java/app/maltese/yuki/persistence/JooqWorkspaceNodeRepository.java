package app.maltese.yuki.persistence;

import app.maltese.yuki.common.crypto.PathNormalizer;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import app.maltese.yuki.domain.workspace.WorkspaceNodeRepository;
import app.maltese.yuki.domain.workspace.WorkspaceNodeType;
import app.maltese.yuki.persistence.jooq.tables.records.WorkspaceNodesRecord;
import org.jooq.DSLContext;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.WorkspaceNodes.WORKSPACE_NODES;

public final class JooqWorkspaceNodeRepository implements WorkspaceNodeRepository {

    private final DSLContext dsl;

    public JooqWorkspaceNodeRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<WorkspaceNode> findActiveByPath(UUID userId, String normalizedPath) {
        DomainPreconditions.requireNonNull(userId, "userId");
        String path = PathNormalizer.normalizeNonRoot(normalizedPath);
        return dsl.selectFrom(WORKSPACE_NODES)
                .where(WORKSPACE_NODES.USER_ID.eq(userId)
                        .and(WORKSPACE_NODES.PATH.eq(path))
                        .and(WORKSPACE_NODES.DELETED_AT.isNull()))
                .fetchOptional(JooqWorkspaceNodeRepository::map);
    }

    @Override
    public List<WorkspaceNode> listChildren(UUID userId, String normalizedParentPath) {
        DomainPreconditions.requireNonNull(userId, "userId");
        String parent = PathNormalizer.normalizeAllowRoot(normalizedParentPath);
        return dsl.selectFrom(WORKSPACE_NODES)
                .where(WORKSPACE_NODES.USER_ID.eq(userId)
                        .and(WORKSPACE_NODES.PARENT_PATH.eq(parent))
                        .and(WORKSPACE_NODES.DELETED_AT.isNull()))
                .orderBy(WORKSPACE_NODES.NODE_TYPE.asc(), WORKSPACE_NODES.NAME.asc())
                .fetch(JooqWorkspaceNodeRepository::map);
    }

    @Override
    public WorkspaceNode upsertDirectory(UUID userId, String normalizedPath) {
        DomainPreconditions.requireNonNull(userId, "userId");
        String path = PathNormalizer.normalizeNonRoot(normalizedPath);
        String parent = PathNormalizer.parentPath(path);
        String name = PathNormalizer.fileName(path);

        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            Optional<WorkspaceNodesRecord> existing = tx.selectFrom(WORKSPACE_NODES)
                    .where(WORKSPACE_NODES.USER_ID.eq(userId)
                            .and(WORKSPACE_NODES.PATH.eq(path))
                            .and(WORKSPACE_NODES.DELETED_AT.isNull()))
                    .forUpdate()
                    .fetchOptional();
            if (existing.isPresent()) {
                WorkspaceNodesRecord r = existing.get();
                if (!WorkspaceNodeType.DIRECTORY.wireValue().equals(r.getNodeType())) {
                    throw new IllegalStateException("file already exists at path: " + path);
                }
                return map(r);
            }
            WorkspaceNodesRecord inserted = tx.insertInto(WORKSPACE_NODES)
                    .set(WORKSPACE_NODES.USER_ID, userId)
                    .set(WORKSPACE_NODES.PATH, path)
                    .set(WORKSPACE_NODES.PARENT_PATH, parent)
                    .set(WORKSPACE_NODES.NAME, name)
                    .set(WORKSPACE_NODES.NODE_TYPE, WorkspaceNodeType.DIRECTORY.wireValue())
                    .set(WORKSPACE_NODES.MIME_TYPE, "inode/directory")
                    .returning()
                    .fetchSingle();
            return map(inserted);
        });
    }

    @Override
    public WorkspaceNode upsertFile(
            UUID userId,
            String normalizedPath,
            String mimeType,
            long sizeBytes,
            String newEtag,
            String expectedEtag,
            String storageKey,
            String textPreview) {
        DomainPreconditions.requireNonNull(userId, "userId");
        String path = PathNormalizer.normalizeNonRoot(normalizedPath);
        String parent = PathNormalizer.parentPath(path);
        String name = PathNormalizer.fileName(path);
        DomainPreconditions.requireNonNegative(sizeBytes, "sizeBytes");

        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            Optional<WorkspaceNodesRecord> existing = tx.selectFrom(WORKSPACE_NODES)
                    .where(WORKSPACE_NODES.USER_ID.eq(userId)
                            .and(WORKSPACE_NODES.PATH.eq(path))
                            .and(WORKSPACE_NODES.DELETED_AT.isNull()))
                    .forUpdate()
                    .fetchOptional();

            if (existing.isPresent()) {
                WorkspaceNodesRecord current = existing.get();
                if (!WorkspaceNodeType.FILE.wireValue().equals(current.getNodeType())) {
                    throw new IllegalStateException("directory exists at path: " + path);
                }
                if (expectedEtag != null && !expectedEtag.equals(current.getEtag())) {
                    throw new IllegalStateException(
                            "etag mismatch for " + path + ": expected=" + expectedEtag + " actual=" + current.getEtag());
                }
                WorkspaceNodesRecord updated = tx.update(WORKSPACE_NODES)
                        .set(WORKSPACE_NODES.MIME_TYPE, mimeType == null ? current.getMimeType() : mimeType)
                        .set(WORKSPACE_NODES.SIZE_BYTES, sizeBytes)
                        .set(WORKSPACE_NODES.ETAG, newEtag == null ? "" : newEtag)
                        .set(WORKSPACE_NODES.VERSION, current.getVersion() + 1L)
                        .set(WORKSPACE_NODES.STORAGE_KEY, storageKey == null ? "" : storageKey)
                        .set(WORKSPACE_NODES.TEXT_PREVIEW, textPreview == null ? "" : textPreview)
                        .set(WORKSPACE_NODES.UPDATED_AT, now)
                        .where(WORKSPACE_NODES.ID.eq(current.getId()))
                        .returning()
                        .fetchSingle();
                return map(updated);
            }

            if (expectedEtag != null && !expectedEtag.isBlank()) {
                throw new IllegalStateException("expected etag on non-existent path: " + path);
            }
            WorkspaceNodesRecord inserted = tx.insertInto(WORKSPACE_NODES)
                    .set(WORKSPACE_NODES.USER_ID, userId)
                    .set(WORKSPACE_NODES.PATH, path)
                    .set(WORKSPACE_NODES.PARENT_PATH, parent)
                    .set(WORKSPACE_NODES.NAME, name)
                    .set(WORKSPACE_NODES.NODE_TYPE, WorkspaceNodeType.FILE.wireValue())
                    .set(WORKSPACE_NODES.MIME_TYPE, mimeType == null ? "application/octet-stream" : mimeType)
                    .set(WORKSPACE_NODES.SIZE_BYTES, sizeBytes)
                    .set(WORKSPACE_NODES.ETAG, newEtag == null ? "" : newEtag)
                    .set(WORKSPACE_NODES.STORAGE_KEY, storageKey == null ? "" : storageKey)
                    .set(WORKSPACE_NODES.TEXT_PREVIEW, textPreview == null ? "" : textPreview)
                    .returning()
                    .fetchSingle();
            return map(inserted);
        });
    }

    @Override
    public int softDeleteSubtree(UUID userId, String normalizedPath) {
        DomainPreconditions.requireNonNull(userId, "userId");
        String path = PathNormalizer.normalizeNonRoot(normalizedPath);
        String prefix = path + "/";
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        return dsl.update(WORKSPACE_NODES)
                .set(WORKSPACE_NODES.DELETED_AT, now)
                .set(WORKSPACE_NODES.UPDATED_AT, now)
                .where(WORKSPACE_NODES.USER_ID.eq(userId)
                        .and(WORKSPACE_NODES.DELETED_AT.isNull())
                        .and(WORKSPACE_NODES.PATH.eq(path)
                                .or(WORKSPACE_NODES.PATH.startsWith(prefix))))
                .execute();
    }

    private static WorkspaceNode map(WorkspaceNodesRecord r) {
        return new WorkspaceNode(
                r.getId(),
                r.getUserId(),
                r.getPath(),
                r.getParentPath(),
                r.getName(),
                JooqSupport.wire(WorkspaceNodeType.class, r.getNodeType()),
                r.getMimeType(),
                r.getSizeBytes(),
                r.getEtag(),
                r.getVersion(),
                r.getStorageKey(),
                r.getTextPreview(),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
