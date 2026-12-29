package app.maltese.yuki.execution.browser;

import app.maltese.yuki.common.crypto.Hashing;

import app.maltese.yuki.common.path.PathNormalizer;
import app.maltese.yuki.domain.browser.BrowserProvider;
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
 * and {@code /workspace} inside an assistant's browser sandbox, routed uniformly through
 * {@link BrowserDaemonClient} so both E2B and local/Docker modes work identically.
 */
public final class BrowserWorkspaceSyncService {

    public static final String REMOTE_WORKSPACE_ROOT = "/workspace";
    private static final int MAX_SYNC_FILE_BYTES = 10 * 1024 * 1024;
    private static final int MAX_TREE_DEPTH = 16;

    private final WorkspaceFileSystem workspaceFileSystem;
    private final BrowserDaemonClient daemonClient;

    public BrowserWorkspaceSyncService(WorkspaceFileSystem workspaceFileSystem, BrowserDaemonClient daemonClient) {
        this.workspaceFileSystem = DomainPreconditions.requireNonNull(workspaceFileSystem, "workspaceFileSystem");
        this.daemonClient = DomainPreconditions.requireNonNull(daemonClient, "daemonClient");
    }

    public BrowserProvider.SyncStats syncToSandbox(
            UUID userId,
            UUID assistantId,
            String daemonBaseUrl,
            String trafficToken) {
        return syncToSandbox(userId, assistantId, daemonBaseUrl, SandboxAuthTokens.daemonOnly(trafficToken));
    }

    public BrowserProvider.SyncStats syncToSandbox(
            UUID userId,
            UUID assistantId,
            String daemonBaseUrl,
            SandboxAuthTokens authTokens) {
        return syncToSandbox(userId, assistantId, daemonBaseUrl, authTokens, "");
    }

    public BrowserProvider.SyncStats syncToSandbox(
            UUID userId,
            UUID assistantId,
            String daemonBaseUrl,
            SandboxAuthTokens authTokens,
            String remoteSubdir) {
        String subdir = normalizeSubdir(remoteSubdir);
        Map<String, String> remoteHashes = listRemoteHashes(daemonBaseUrl, authTokens, subdir);
        List<WorkspaceTreeNode> tree = workspaceFileSystem.listTree(userId, assistantId, "", MAX_TREE_DEPTH);

        int[] counters = new int[2]; // [0] = uploaded, [1] = skipped
        uploadTree(userId, assistantId, daemonBaseUrl, authTokens, subdir, tree, remoteHashes, counters);
        return new BrowserProvider.SyncStats(counters[0], 0, counters[1]);
    }

    public BrowserProvider.SyncStats syncFromSandbox(
            UUID userId,
            UUID assistantId,
            String daemonBaseUrl,
            String trafficToken) {
        return syncFromSandbox(userId, assistantId, daemonBaseUrl, SandboxAuthTokens.daemonOnly(trafficToken));
    }

    public BrowserProvider.SyncStats syncFromSandbox(
            UUID userId,
            UUID assistantId,
            String daemonBaseUrl,
            SandboxAuthTokens authTokens) {
        return syncFromSandbox(userId, assistantId, daemonBaseUrl, authTokens, "");
    }

    public BrowserProvider.SyncStats syncFromSandbox(
            UUID userId,
            UUID assistantId,
            String daemonBaseUrl,
            SandboxAuthTokens authTokens,
            String remoteSubdir) {
        String subdir = normalizeSubdir(remoteSubdir);
        Map<String, String> remoteHashes = listRemoteHashes(daemonBaseUrl, authTokens, subdir);
        if (remoteHashes.isEmpty()) {
            return new BrowserProvider.SyncStats(0, 0, 0);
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
            String remotePath = subdir.isEmpty() ? relPath : subdir + "/" + relPath;
            byte[] remoteBytes = daemonClient.readFile(daemonBaseUrl, authTokens, remotePath);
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
        return new BrowserProvider.SyncStats(0, downloaded, skipped);
    }

    private void uploadTree(
            UUID userId,
            UUID assistantId,
            String daemonBaseUrl,
            SandboxAuthTokens authTokens,
            String subdir,
            List<WorkspaceTreeNode> nodes,
            Map<String, String> remoteHashes,
            int[] counters) {
        for (WorkspaceTreeNode treeNode : nodes) {
            if (treeNode.nodeType() == WorkspaceNodeType.DIRECTORY) {
                uploadTree(userId, assistantId, daemonBaseUrl, authTokens, subdir, treeNode.children(), remoteHashes, counters);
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
            String remotePath = subdir.isEmpty() ? relPath : subdir + "/" + relPath;
            daemonClient.writeFile(daemonBaseUrl, authTokens, remotePath, bytes);
            counters[0]++;
        }
    }

    private Map<String, String> listRemoteHashes(String daemonBaseUrl, SandboxAuthTokens authTokens, String subdir) {
        BrowserProvider.ShellResult res = daemonClient.execShell(
                daemonBaseUrl,
                authTokens,
                "find . -maxdepth 16 -type f -size -10M -exec sha256sum {} + 2>/dev/null || true",
                subdir,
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
            String path = trimmed.substring(sep).trim();
            if (path.startsWith("./")) {
                path = path.substring(2);
            } else if (path.startsWith(REMOTE_WORKSPACE_ROOT + "/")) {
                path = path.substring((REMOTE_WORKSPACE_ROOT + "/").length());
            }
            if (!subdir.isEmpty() && path.startsWith(subdir + "/")) {
                path = path.substring(subdir.length() + 1);
            }
            if (!path.isBlank() && !path.startsWith(".git/")) {
                hashes.put(path, hash);
            }
        }
        return hashes;
    }

    private static String normalizeSubdir(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.trim().replace('\\', '/');
        while (trimmed.startsWith("/")) trimmed = trimmed.substring(1);
        while (trimmed.endsWith("/")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        return trimmed;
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
        return Hashing.sha256Hex(bytes);
    }
}
