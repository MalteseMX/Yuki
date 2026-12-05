package app.maltese.yuki.common.crypto;

import java.util.ArrayList;
import java.util.List;

/**
 * Strict normalizer for relative workspace paths to prevent directory traversal and ambiguous keys.
 *
 * <p>Normalized root is represented as {@code ""}; all non-root paths omit leading and trailing
 * slashes (e.g. {@code "research-notes/a.md"}).
 */
public final class PathNormalizer {

    public static final int MAX_PATH_LENGTH = 512;
    public static final int MAX_SEGMENT_LENGTH = 128;

    private PathNormalizer() {
    }

    /**
     * Normalizes a relative workspace path. Allows empty string or {@code "/"} to denote root.
     */
    public static String normalizeAllowRoot(String rawPath) {
        if (rawPath == null) {
            return "";
        }
        String trimmed = rawPath.trim();
        if (trimmed.isEmpty() || "/".equals(trimmed) || ".".equals(trimmed)) {
            return "";
        }
        return normalizeInternal(trimmed);
    }

    /**
     * Normalizes a non-root relative workspace path (for files or subdirectories).
     */
    public static String normalizeNonRoot(String rawPath) {
        String normalized = normalizeAllowRoot(rawPath);
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("workspace path must not be root or empty");
        }
        return normalized;
    }

    /**
     * Returns the parent directory path (empty string for top-level entries).
     */
    public static String parentPath(String normalizedNonRootPath) {
        String path = normalizeNonRoot(normalizedNonRootPath);
        int lastSlash = path.lastIndexOf('/');
        return lastSlash < 0 ? "" : path.substring(0, lastSlash);
    }

    /**
     * Returns the final path segment (file or directory name).
     */
    public static String fileName(String normalizedNonRootPath) {
        String path = normalizeNonRoot(normalizedNonRootPath);
        int lastSlash = path.lastIndexOf('/');
        return lastSlash < 0 ? path : path.substring(lastSlash + 1);
    }

    private static String normalizeInternal(String raw) {
        if (raw.length() > MAX_PATH_LENGTH) {
            throw new IllegalArgumentException("workspace path exceeds max length " + MAX_PATH_LENGTH);
        }
        if (raw.indexOf('\0') >= 0 || raw.indexOf('\\') >= 0) {
            throw new IllegalArgumentException("workspace path contains forbidden characters");
        }
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                throw new IllegalArgumentException("workspace path contains control characters");
            }
        }
        String stripped = raw;
        while (stripped.startsWith("/")) {
            stripped = stripped.substring(1);
        }
        while (stripped.endsWith("/")) {
            stripped = stripped.substring(0, stripped.length() - 1);
        }
        if (stripped.isEmpty()) {
            return "";
        }

        String[] rawSegments = stripped.split("/");
        List<String> segments = new ArrayList<>(rawSegments.length);
        for (String seg : rawSegments) {
            if (seg.isEmpty() || ".".equals(seg)) {
                throw new IllegalArgumentException("workspace path contains empty or '.' segment");
            }
            if ("..".equals(seg)) {
                throw new IllegalArgumentException("workspace path traversal ('..') is forbidden");
            }
            if (seg.length() > MAX_SEGMENT_LENGTH) {
                throw new IllegalArgumentException("workspace path segment exceeds max length " + MAX_SEGMENT_LENGTH);
            }
            segments.add(seg);
        }
        String joined = String.join("/", segments);
        if (joined.length() > MAX_PATH_LENGTH) {
            throw new IllegalArgumentException("workspace path exceeds max length " + MAX_PATH_LENGTH);
        }
        return joined;
    }
}
