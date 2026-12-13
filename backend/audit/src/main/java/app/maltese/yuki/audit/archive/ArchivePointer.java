package app.maltese.yuki.audit.archive;

/**
 * Byte-exact pointer into a concatenated GZIP NDJSON archive object in RustFS.
 */
public record ArchivePointer(
        String bucket,
        String key,
        long offset,
        int length
) {
}
