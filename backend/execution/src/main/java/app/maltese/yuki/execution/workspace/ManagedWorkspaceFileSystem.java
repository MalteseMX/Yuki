package app.maltese.yuki.execution.workspace;

import app.maltese.yuki.common.crypto.PathNormalizer;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.workspace.ObjectStoragePort;
import app.maltese.yuki.domain.workspace.WorkspaceFileContent;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import app.maltese.yuki.domain.workspace.WorkspaceNodeRepository;
import app.maltese.yuki.domain.workspace.WorkspaceNodeType;
import app.maltese.yuki.domain.workspace.WorkspaceSearchHit;
import app.maltese.yuki.domain.workspace.WorkspaceTreeNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Managed per-assistant workspace filesystem backed by PostgreSQL {@code workspace_nodes} +
 * RustFS S3 object storage + SHA-256 ETag optimistic locking.
 */
public final class ManagedWorkspaceFileSystem implements WorkspaceFileSystem {

    private static final int MAX_PREVIEW_CHARS = 4_096;
    private static final int MAX_FILE_BYTES = 10 * 1024 * 1024; // 10 MiB

    private final WorkspaceNodeRepository repository;
    private final ObjectStoragePort storage;

    public ManagedWorkspaceFileSystem(WorkspaceNodeRepository repository, ObjectStoragePort storage) {
        this.repository = DomainPreconditions.requireNonNull(repository, "repository");
        this.storage = DomainPreconditions.requireNonNull(storage, "storage");
    }

    @Override
    public List<WorkspaceTreeNode> listTree(UUID userId, UUID assistantId, String path, int depth) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        String normalized = PathNormalizer.normalizeAllowRoot(path);
        int boundedDepth = Math.max(1, Math.min(8, depth <= 0 ? 2 : depth));
        return buildChildren(userId, assistantId, normalized, boundedDepth);
    }

    private List<WorkspaceTreeNode> buildChildren(UUID userId, UUID assistantId, String parentPath, int remainingDepth) {
        List<WorkspaceNode> children = repository.listChildren(userId, assistantId, parentPath);
        List<WorkspaceTreeNode> result = new ArrayList<>(children.size());
        for (WorkspaceNode child : children) {
            if (child.nodeType() == WorkspaceNodeType.DIRECTORY) {
                if (remainingDepth > 1) {
                    List<WorkspaceTreeNode> sub = buildChildren(userId, assistantId, child.path(), remainingDepth - 1);
                    result.add(WorkspaceTreeNode.from(child, !sub.isEmpty(), sub));
                } else {
                    boolean hasKids = !repository.listChildren(userId, assistantId, child.path()).isEmpty();
                    result.add(WorkspaceTreeNode.from(child, hasKids, List.of()));
                }
            } else {
                result.add(WorkspaceTreeNode.from(child, false, List.of()));
            }
        }
        return result;
    }

    @Override
    public Optional<WorkspaceFileContent> readFile(UUID userId, UUID assistantId, String path) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        String normalized = PathNormalizer.normalizeNonRoot(path);
        Optional<WorkspaceNode> nodeOpt = repository.findActiveByPath(userId, assistantId, normalized);
        if (nodeOpt.isEmpty()) {
            return Optional.empty();
        }
        WorkspaceNode node = nodeOpt.get();
        if (node.nodeType() != WorkspaceNodeType.FILE) {
            throw new IllegalStateException("path is a directory, not a file: " + normalized);
        }
        byte[] bytes = (node.storageKey() != null && !node.storageKey().isBlank())
                ? storage.getObject(node.storageKey())
                        .orElseGet(() -> node.textPreview().getBytes(StandardCharsets.UTF_8))
                : node.textPreview().getBytes(StandardCharsets.UTF_8);
        String text = isTextMime(node.mimeType()) ? new String(bytes, StandardCharsets.UTF_8) : "";
        return Optional.of(new WorkspaceFileContent(node, bytes, text));
    }

    @Override
    public WorkspaceNode writeTextFile(UUID userId, UUID assistantId, String path, String content, String expectedEtag) {
        String normalized = PathNormalizer.normalizeNonRoot(path);
        byte[] bytes = (content == null ? "" : content).getBytes(StandardCharsets.UTF_8);
        return writeBinaryFile(userId, assistantId, normalized, bytes, guessMimeType(normalized), expectedEtag);
    }

    @Override
    public WorkspaceNode writeBinaryFile(
            UUID userId, UUID assistantId, String path, byte[] bytes, String mimeType, String expectedEtag) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        String normalized = PathNormalizer.normalizeNonRoot(path);
        byte[] safeBytes = bytes == null ? new byte[0] : bytes;
        if (safeBytes.length > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("file exceeds maximum allowed size of " + MAX_FILE_BYTES + " bytes");
        }

        ensureParentDirectories(userId, assistantId, normalized);

        String effectiveMime = (mimeType == null || mimeType.isBlank()) ? guessMimeType(normalized) : mimeType;
        String newEtag = sha256Hex(safeBytes);
        String storageKey = "workspaces/" + userId + "/" + assistantId + "/"
                + UUID.randomUUID() + "-" + newEtag.substring(0, 12);
        String preview = isTextMime(effectiveMime) ? buildPreview(safeBytes) : "";

        storage.putObject(storageKey, safeBytes, effectiveMime);
        try {
            return repository.upsertFile(
                    userId, assistantId, normalized, effectiveMime, safeBytes.length,
                    newEtag, expectedEtag, storageKey, preview);
        } catch (RuntimeException ex) {
            storage.deleteObject(storageKey);
            throw ex;
        }
    }

    @Override
    public WorkspaceNode mkdir(UUID userId, UUID assistantId, String path) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        String normalized = PathNormalizer.normalizeNonRoot(path);
        ensureParentDirectories(userId, assistantId, normalized);
        return repository.upsertDirectory(userId, assistantId, normalized);
    }

    @Override
    public WorkspaceNode move(UUID userId, UUID assistantId, String fromPath, String toPath) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        String src = PathNormalizer.normalizeNonRoot(fromPath);
        String dst = PathNormalizer.normalizeNonRoot(toPath);
        ensureParentDirectories(userId, assistantId, dst);
        return repository.moveSubtree(userId, assistantId, src, dst);
    }

    @Override
    public int delete(UUID userId, UUID assistantId, String path, boolean recursive) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        String normalized = PathNormalizer.normalizeNonRoot(path);
        WorkspaceNode target = repository.findActiveByPath(userId, assistantId, normalized)
                .orElseThrow(() -> new IllegalStateException("path not found: " + normalized));

        if (target.nodeType() == WorkspaceNodeType.DIRECTORY && !recursive) {
            if (!repository.listChildren(userId, assistantId, normalized).isEmpty()) {
                throw new IllegalStateException("directory is not empty (pass recursive=true): " + normalized);
            }
        }
        return repository.softDeleteSubtree(userId, assistantId, normalized);
    }

    @Override
    public List<WorkspaceSearchHit> search(UUID userId, UUID assistantId, String query, int limit) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        if (query == null || query.isBlank()) {
            return List.of();
        }
        List<WorkspaceNode> nodes = repository.searchByPathOrPreview(userId, assistantId, query, limit);
        List<WorkspaceSearchHit> hits = new ArrayList<>(nodes.size());
        for (WorkspaceNode node : nodes) {
            String snippet = extractSnippet(node.textPreview(), query);
            hits.add(new WorkspaceSearchHit(node, 1, snippet));
        }
        return hits;
    }

    @Override
    public List<WorkspaceSearchHit> grep(UUID userId, UUID assistantId, String pathPrefix, String pattern, int maxMatches) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonBlank(pattern, "pattern");
        int limit = Math.max(1, Math.min(200, maxMatches <= 0 ? 50 : maxMatches));

        Pattern compiled;
        try {
            compiled = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE);
        } catch (PatternSyntaxException ex) {
            compiled = Pattern.compile(Pattern.quote(pattern), Pattern.CASE_INSENSITIVE);
        }

        List<WorkspaceNode> nodes = repository.listSubtree(userId, assistantId, pathPrefix == null ? "" : pathPrefix);
        List<WorkspaceSearchHit> hits = new ArrayList<>();
        for (WorkspaceNode node : nodes) {
            if (hits.size() >= limit) {
                break;
            }
            if (node.nodeType() != WorkspaceNodeType.FILE || !isTextMime(node.mimeType())) {
                continue;
            }
            Optional<WorkspaceFileContent> contentOpt = readFile(userId, assistantId, node.path());
            if (contentOpt.isEmpty()) {
                continue;
            }
            String[] lines = contentOpt.get().textContent().split("\r?\n", -1);
            for (int i = 0; i < lines.length && hits.size() < limit; i++) {
                if (compiled.matcher(lines[i]).find()) {
                    hits.add(new WorkspaceSearchHit(node, i + 1, truncate(lines[i].trim(), 240)));
                }
            }
        }
        return hits;
    }

    private void ensureParentDirectories(UUID userId, UUID assistantId, String normalizedPath) {
        String parent = PathNormalizer.parentPath(normalizedPath);
        if (parent.isEmpty()) {
            return;
        }
        String[] parts = parent.split("/");
        StringBuilder current = new StringBuilder();
        for (String seg : parts) {
            if (!current.isEmpty()) {
                current.append('/');
            }
            current.append(seg);
            String dirPath = current.toString();
            if (repository.findActiveByPath(userId, assistantId, dirPath).isEmpty()) {
                repository.upsertDirectory(userId, assistantId, dirPath);
            }
        }
    }

    public static String guessMimeType(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".md") || lower.endsWith(".markdown")) return "text/markdown";
        if (lower.endsWith(".csv")) return "text/csv";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".yaml") || lower.endsWith(".yml")) return "text/yaml";
        if (lower.endsWith(".xml")) return "application/xml";
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
        if (lower.endsWith(".css")) return "text/css";
        if (lower.endsWith(".js") || lower.endsWith(".mjs")) return "text/javascript";
        if (lower.endsWith(".ts") || lower.endsWith(".tsx")) return "text/typescript";
        if (lower.endsWith(".java") || lower.endsWith(".py") || lower.endsWith(".go")
                || lower.endsWith(".rs") || lower.endsWith(".sql") || lower.endsWith(".sh")
                || lower.endsWith(".txt") || lower.endsWith(".toml") || lower.endsWith(".env")) {
            return "text/plain";
        }
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".pdf")) return "application/pdf";
        return "application/octet-stream";
    }

    public static boolean isTextMime(String mimeType) {
        if (mimeType == null) {
            return false;
        }
        return mimeType.startsWith("text/")
                || mimeType.equals("application/json")
                || mimeType.equals("application/xml")
                || mimeType.equals("image/svg+xml");
    }

    private static String buildPreview(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        return text.length() <= MAX_PREVIEW_CHARS ? text : text.substring(0, MAX_PREVIEW_CHARS);
    }

    private static String extractSnippet(String preview, String query) {
        if (preview == null || preview.isBlank()) {
            return "";
        }
        String lower = preview.toLowerCase(Locale.ROOT);
        int idx = lower.indexOf(query.trim().toLowerCase(Locale.ROOT));
        if (idx < 0) {
            return truncate(preview.replace('\n', ' ').trim(), 160);
        }
        int start = Math.max(0, idx - 40);
        int end = Math.min(preview.length(), idx + query.length() + 100);
        return preview.substring(start, end).replace('\n', ' ').trim();
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
