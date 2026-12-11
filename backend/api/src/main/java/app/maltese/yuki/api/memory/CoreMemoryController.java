package app.maltese.yuki.api.memory;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.CoreMemoryEntry;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.CoreMemorySection;
import app.maltese.yuki.domain.memory.CoreMemoryTree;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/assistants/{assistantId}/core-memory")
public final class CoreMemoryController {

    private final AuthService authService;
    private final AssistantRepository assistants;
    private final CoreMemoryRepository coreMemory;

    public CoreMemoryController(
            AuthService authService,
            AssistantRepository assistants,
            CoreMemoryRepository coreMemory) {
        this.authService = authService;
        this.assistants = assistants;
        this.coreMemory = coreMemory;
    }

    public record CoreMemoryEntryView(
            UUID id,
            UUID sectionId,
            String entryKey,
            String content,
            Instant updatedAt
    ) {
        static CoreMemoryEntryView from(CoreMemoryEntry e) {
            return new CoreMemoryEntryView(e.id(), e.sectionId(), e.entryKey(), e.content(), e.updatedAt());
        }
    }

    public record CoreMemorySectionView(
            UUID id,
            String slug,
            String title,
            String description,
            List<CoreMemoryEntryView> entries
    ) {
        static CoreMemorySectionView from(CoreMemorySection s) {
            return new CoreMemorySectionView(
                    s.id(), s.slug(), s.title(), s.description(),
                    s.entries().stream().map(CoreMemoryEntryView::from).toList());
        }
    }

    public record CoreMemoryTreeView(
            UUID assistantId,
            long latestRev,
            List<CoreMemorySectionView> sections
    ) {
        static CoreMemoryTreeView from(CoreMemoryTree tree) {
            return new CoreMemoryTreeView(
                    tree.assistantId(),
                    tree.latestRev(),
                    tree.sections().stream().map(CoreMemorySectionView::from).toList());
        }
    }

    @GetMapping
    public CoreMemoryTreeView getCoreMemory(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        assistants.findById(principal.subjectId(), assistantId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "assistant not found"));
        return CoreMemoryTreeView.from(coreMemory.loadTree(principal.subjectId(), assistantId));
    }

    @DeleteMapping("/entries/{entryId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteEntry(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId,
            @PathVariable UUID entryId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        assistants.findById(principal.subjectId(), assistantId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "assistant not found"));
        coreMemory.deleteEntryById(principal.subjectId(), assistantId, entryId, CoreMemoryAuthor.USER)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "core memory entry not found"));
    }
}
