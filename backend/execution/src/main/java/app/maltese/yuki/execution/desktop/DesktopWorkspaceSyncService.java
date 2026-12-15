package app.maltese.yuki.execution.desktop;

import app.maltese.yuki.common.crypto.PathNormalizer;
import app.maltese.yuki.domain.desktop.DesktopProvider;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.workspace.WorkspaceFileContent;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.domain.workspace.WorkspaceNodeType;
import app.maltese.yuki.domain.workspace.WorkspaceTreeNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Bidirectional incremental workspace synchronizer between {@link WorkspaceFileSystem} (PG + RustFS)
 * and {@code /workspace} inside an assistant's cloud desktop sandbox.
 */
public final class DesktopWorkspaceSyncService {

    public static final String REMOTE_WORKSPACE_ROOT = "/workspace";
    private static final int MAX_SYNC_FILE_BYTES = 10 * 1024 * 1024;
    private static final int MAX_TREE_DEPTH = 16;

    private final WorkspaceFileSystem workspaceFileSystem;
    private final E2bHttpClient e2bClient;

    public DesktopWorkspaceSyncService(WorkspaceFileSystem workspaceFileSystem, E2bHttpClient e2bClient) {
        this.workspaceFileSystem = DomainPreconditions.requireNonNull(workspaceFileSystem, "workspaceFileSystem");
        this.e2bClient = DomainPreconditions.requireNonNull(e2bClient, "e2bClient");
    }

    public DesktopProvider.SyncStats syncToDesktop(
            UUID userId,
            UUID assistantId,
            String sandboxId,
            String envdToken) {
        e2bClient.execCommand(sandboxId, envdToken, "mkdir -p " + REMOTE_WORKSPACE_ROOT, Map.of(), 15);
        Map<String, String> remoteHashes = listRemoteHashes(sandboxId, envdToken);
        List<WorkspaceTreeNode> tree = workspaceFileSystem.listTree(userId, assistantId, "", MAX_TREE_DEPTH);

        int[] counters = new int[2]; // [0] = uploaded, [1] = skipped
        uploadTree(userId, assistantId, sandboxId, envdToken, tree, remoteHashes, counters);
        return new DesktopProvider.SyncStats(counters[0], 0, counters[1]);
    }

    public DesktopProvider.SyncStats syncFromDesktop(
            UUID userId,
            UUID assistantId,
            String sandboxId,
            String envdToken) {
        Map<String, String> remoteHashes = listRemoteHashes(sandboxId, envdToken);
        if (remoteHashes.isEmpty()) {
            return new DesktopProvider.SyncStats(0, 0, 0);
        }
        int downloaded = 0;
        int skipped = 0;
        for (Map.Entry<String, String> entry : remoteHashes.entrySet()) {
            String relPath;
            try {
                relPath = PathNormalizer.normalizeNonRoot(entry.getKey());
            } catch (IllegalArgumentException ex) {
                skipped++;
                continue;
            }
            if (relPath.isEmpty()) {
                skipped++;
                continue;
            }
            Optional<WorkspaceFileContent> existing = workspaceFileSystem.readFile(userId, assistantId, relPath);
            if (existing.isPresent() && sha256Hex(existing.get().bytes()).equalsIgnoreCase(entry.getValue())) {
                skipped++;
                continue;
            }
            byte[] remoteBytes = e2bClient.readFile(sandboxId, envdToken, REMOTE_WORKSPACE_ROOT + "/" + relPath);
            if (remoteBytes.length > MAX_SYNC_FILE_BYTES) {
                skipped++;
                continue;
            }
            String expectedEtag = existing.map(c -> c.node().etag()).orElse(null);
            if (isLikelyUtf8Text(relPath, remoteBytes)) {
                workspaceFileSystem.writeTextFile(
                        userId, assistantId, relPath, new String(remoteBytes, StandardCharsets.UTF_8), expectedEtag);
            } else {
                workspaceFileSystem.writeBinaryFile(
                        userId, assistantId, relPath, remoteBytes, "application/octet-stream", expectedEtag);
            }
            downloaded++;
        }
        return new DesktopProvider.SyncStats(0, downloaded, skipped);
    }

    private void uploadTree(
            UUID userId,
            UUID assistantId,
            String sandboxId,
            String envdToken,
            List<WorkspaceTreeNode> nodes,
            Map<String, String> remoteHashes,
            int[] counters) {
        for (WorkspaceTreeNode treeNode : nodes) {
            if (treeNode.nodeType() == WorkspaceNodeType.DIRECTORY) {
                uploadTree(userId, assistantId, sandboxId, envdToken, treeNode.children(), remoteHashes, counters);
                continue;
            }
            String relPath;
            try {
                relPath = PathNormalizer.normalizeNonRoot(treeNode.path());
            } catch (IllegalArgumentException ex) {
                counters[1]++;
                continue;
            }
            Optional<WorkspaceFileContent> contentOpt = workspaceFileSystem.readFile(userId, assistantId, relPath);
            if (contentOpt.isEmpty()) {
                counters[1]++;
                continue;
            }
            byte[] bytes = contentOpt.get().bytes();
            if (bytes.length > MAX_SYNC_FILE_BYTES) {
                counters[1]++;
                continue;
            }
            String localHash = sha256Hex(bytes);
            if (localHash.equalsIgnoreCase(remoteHashes.get(relPath))) {
                counters[1]++;
                continue;
            }
            e2bClient.writeFile(sandboxId, envdToken, REMOTE_WORKSPACE_ROOT + "/" + relPath, bytes);
            counters[0]++;
        }
    }

    private Map<String, String> listRemoteHashes(String sandboxId, String envdToken) {
        DesktopProvider.ExecResult res = e2bClient.execCommand(
                sandboxId,
                envdToken,
                "if [ -d /workspace ]; then find /workspace -maxdepth 16 -type f -size -10M -exec sha256sum {} + 2>/dev/null; fi",
                Map.of(),
                30);
        Map<String, String> hashes = new HashMap<>();
        if (res.exitCode() != 0 || res.stdout().isBlank()) {
            return hashes;
        }
        for (String line : res.stdout().split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int sep = trimmed.indexOf(' ');
            if (sep <= 0) {
                continue;
            }
            String hash = trimmed.substring(0, sep).trim();
            String fullPath = trimmed.substring(sep).trim();
            if (fullPath.startsWith(REMOTE_WORKSPACE_ROOT + "/")) {
                String rel = fullPath.substring((REMOTE_WORKSPACE_ROOT + "/").length());
                if (!rel.isBlank() && !rel.startsWith(".git/")) {
                    hashes.put(rel, hash);
                }
            }
        }
        return hashes;
    }

    private static boolean isLikelyUtf8Text(String path, byte[] bytes) {
        String lower = path.toLowerCase();
        if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".pdf") || lower.endsWith(".zip") || lower.endsWith(".gz")) {
            return false;
        }
        int limit = Math.min(bytes.length, 4096);
        for (int i = 0; i < limit; i++) {
            if (bytes[i] == 0) {
                return false;
            }
        }
        return true;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
