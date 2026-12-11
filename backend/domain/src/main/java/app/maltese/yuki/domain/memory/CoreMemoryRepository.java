package app.maltese.yuki.domain.memory;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CoreMemoryRepository {

    CoreMemoryTree loadTree(UUID userId, UUID assistantId);

    List<CoreMemoryRevision> listRevisionsAfter(UUID userId, UUID assistantId, long sinceRev);

    CoreMemoryEntry upsertEntry(
            UUID userId,
            UUID assistantId,
            String sectionSlug,
            String sectionTitle,
            String entryKey,
            String content,
            CoreMemoryAuthor author,
            UUID sourceRunId,
            Integer sourceStepNo);

    Optional<CoreMemoryRevision> deleteEntryByKey(
            UUID userId,
            UUID assistantId,
            String sectionSlug,
            String entryKey,
            CoreMemoryAuthor author,
            UUID sourceRunId,
            Integer sourceStepNo);

    Optional<CoreMemoryRevision> deleteEntryById(
            UUID userId,
            UUID assistantId,
            UUID entryId,
            CoreMemoryAuthor author);
}
