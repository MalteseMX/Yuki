package app.maltese.yuki.api.memory;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.CoreMemoryTree;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.UUID;

/**
 * Application service encapsulating ownership verification and L1 Core Memory operations for API endpoints.
 */
public final class CoreMemoryService {

    private final AssistantRepository assistants;
    private final CoreMemoryRepository coreMemory;

    public CoreMemoryService(AssistantRepository assistants, CoreMemoryRepository coreMemory) {
        this.assistants = DomainPreconditions.requireNonNull(assistants, "assistants");
        this.coreMemory = DomainPreconditions.requireNonNull(coreMemory, "coreMemory");
    }

    public CoreMemoryTree loadTree(UUID userId, UUID assistantId) {
        requireAssistantOwned(userId, assistantId);
        return coreMemory.loadTree(userId, assistantId);
    }

    public void deleteEntry(UUID userId, UUID assistantId, UUID entryId) {
        requireAssistantOwned(userId, assistantId);
        coreMemory.deleteEntryById(userId, assistantId, entryId, CoreMemoryAuthor.USER)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "core memory entry not found"));
    }

    private void requireAssistantOwned(UUID userId, UUID assistantId) {
        assistants.findById(userId, assistantId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "assistant not found"));
    }
}
