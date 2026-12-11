package app.maltese.yuki.execution.memory;

import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.CoreMemoryEntry;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.CoreMemoryRevision;
import app.maltese.yuki.domain.memory.MemorySearchHit;
import app.maltese.yuki.domain.memory.MemorySearchPort;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.execution.tool.DefaultToolDispatcher;
import app.maltese.yuki.execution.tool.DefaultToolRegistry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MemoryToolsTest {

    @Test
    void memoryToolsAllowReadsForSubAgentsAndRestrictWritesToMainAssistant() {
        UUID uid = UUID.randomUUID();
        UUID aid = UUID.randomUUID();
        UUID runId = UUID.randomUUID();

        CoreMemoryRepository coreRepo = mock(CoreMemoryRepository.class);
        when(coreRepo.upsertEntry(eq(uid), eq(aid), eq("prefs"), eq(""), eq("theme"), eq("sky-blue"),
                eq(CoreMemoryAuthor.MAIN_AGENT), eq(runId), eq(1)))
                .thenReturn(new CoreMemoryEntry(UUID.randomUUID(), uid, aid, UUID.randomUUID(),
                        "theme", "sky-blue", 7L, CoreMemoryAuthor.MAIN_AGENT, Instant.now()));
        when(coreRepo.deleteEntryByKey(eq(uid), eq(aid), eq("prefs"), eq("theme"),
                eq(CoreMemoryAuthor.MAIN_AGENT), eq(runId), eq(1)))
                .thenReturn(Optional.of(new CoreMemoryRevision(8L, uid, aid, "prefs", "theme",
                        "delete", "", runId, 1, CoreMemoryAuthor.MAIN_AGENT, Instant.now())));

        MemorySearchPort searchPort = mock(MemorySearchPort.class);
        when(searchPort.searchMemories(uid, aid, "Tokyo", 5)).thenReturn(List.of(
                new MemorySearchHit("episodic", "m1", 0.03, "", "Moved to Tokyo", List.of("city"), null, Instant.now())));
        when(searchPort.searchConversationDetails(uid, aid, "Temporal", 8)).thenReturn(List.of(
                new MemorySearchHit("context", "99", 1.0, "user_message", "Use Temporal Schedules", List.of(), 1, Instant.now())));

        ObjectMapper mapper = new ObjectMapper();
        DefaultToolRegistry registry = new DefaultToolRegistry();
        MemoryTools.registerAll(registry, coreRepo, searchPort, mapper);
        DefaultToolDispatcher dispatcher = new DefaultToolDispatcher(registry, null, null, null, mapper);

        ToolExecContext mainCtx = new ToolExecContext(uid, aid, runId, runId, 0, 1, 1, UUID.randomUUID(), "main", "goal");
        ToolExecContext subCtx = new ToolExecContext(uid, aid, runId, UUID.randomUUID(), 1, 1, 1, UUID.randomUUID(), "researcher", "sub");

        // Main assistant can upsert and delete core memory
        ToolResult upsertOk = dispatcher.execute(mainCtx, "core_memory_upsert",
                "{\"section\":\"prefs\",\"key\":\"theme\",\"content\":\"sky-blue\"}", 0);
        assertThat(upsertOk.error()).isFalse();
        assertThat(upsertOk.output()).contains("\"rev\":7");

        ToolResult deleteOk = dispatcher.execute(mainCtx, "core_memory_delete",
                "{\"section\":\"prefs\",\"key\":\"theme\"}", 1);
        assertThat(deleteOk.error()).isFalse();
        assertThat(deleteOk.output()).contains("\"deleted\":true");

        // Sub-agent is hard-blocked from writing/deleting core memory
        assertThat(dispatcher.execute(subCtx, "core_memory_upsert",
                "{\"section\":\"prefs\",\"key\":\"theme\",\"content\":\"dark\"}", 0).error()).isTrue();
        assertThat(dispatcher.execute(subCtx, "core_memory_delete",
                "{\"section\":\"prefs\",\"key\":\"theme\"}", 1).error()).isTrue();

        // Sub-agent CAN read memories & conversation details
        ToolResult memSearch = dispatcher.execute(subCtx, "memory_search",
                "{\"query\":\"Tokyo\",\"topK\":5}", 2);
        assertThat(memSearch.error()).isFalse();
        assertThat(memSearch.output()).contains("Moved to Tokyo");

        ToolResult detailSearch = dispatcher.execute(subCtx, "conversation_detail_search",
                "{\"query\":\"Temporal\"}", 3);
        assertThat(detailSearch.error()).isFalse();
        assertThat(detailSearch.output()).contains("Use Temporal Schedules");
    }
}
