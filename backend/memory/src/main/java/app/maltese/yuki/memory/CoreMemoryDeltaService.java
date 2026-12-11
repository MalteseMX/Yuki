package app.maltese.yuki.memory;

import app.maltese.yuki.domain.agent.CoreMemoryDelta;
import app.maltese.yuki.domain.agent.CoreMemoryDeltaProvider;
import app.maltese.yuki.domain.memory.CoreMemoryEntry;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.CoreMemoryRevision;
import app.maltese.yuki.domain.memory.CoreMemorySection;
import app.maltese.yuki.domain.memory.CoreMemoryTree;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Per-assistant L1 Core Memory delta provider for {@code ReminderBuilder} (Platform Invariant #5):
 * injects full baseline when {@code sinceRev == 0}, and only incremental revisions afterward.
 */
public final class CoreMemoryDeltaService implements CoreMemoryDeltaProvider {

    private final CoreMemoryRepository repository;

    public CoreMemoryDeltaService(CoreMemoryRepository repository) {
        this.repository = DomainPreconditions.requireNonNull(repository, "repository");
    }

    @Override
    public Optional<CoreMemoryDelta> loadDelta(UUID userId, UUID assistantId, long sinceRev) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");

        if (sinceRev <= 0L) {
            CoreMemoryTree tree = repository.loadTree(userId, assistantId);
            String rendered = renderBaseline(tree);
            if (rendered.isBlank() && tree.latestRev() == 0L) {
                return Optional.empty();
            }
            return Optional.of(new CoreMemoryDelta(0L, tree.latestRev(), true, rendered));
        }

        List<CoreMemoryRevision> revisions = repository.listRevisionsAfter(userId, assistantId, sinceRev);
        if (revisions.isEmpty()) {
            return Optional.empty();
        }
        long toRev = revisions.get(revisions.size() - 1).rev();
        String rendered = renderRevisions(revisions);
        return Optional.of(new CoreMemoryDelta(sinceRev, toRev, false, rendered));
    }

    public static String renderBaseline(CoreMemoryTree tree) {
        if (tree == null || tree.sections().isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (CoreMemorySection section : tree.sections()) {
            if (section.entries().isEmpty()) {
                continue;
            }
            sb.append("## ").append(section.title()).append(" (").append(section.slug()).append(")\n");
            for (CoreMemoryEntry entry : section.entries()) {
                sb.append("- ").append(entry.entryKey()).append(": ").append(entry.content()).append('\n');
            }
        }
        return sb.toString().trim();
    }

    public static String renderRevisions(List<CoreMemoryRevision> revisions) {
        StringBuilder sb = new StringBuilder();
        for (CoreMemoryRevision rev : revisions) {
            sb.append("[rev ").append(rev.rev()).append("] ")
                    .append(rev.op().toUpperCase()).append(' ')
                    .append(rev.sectionSlug()).append('.').append(rev.entryKey());
            if ("upsert".equalsIgnoreCase(rev.op())) {
                sb.append(" = ").append(rev.valueAfter());
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }
}
