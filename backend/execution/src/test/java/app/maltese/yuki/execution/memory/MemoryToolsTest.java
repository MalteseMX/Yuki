package app.maltese.yuki.execution.memory;

import app.maltese.yuki.domain.agent.ContextGrepRequest;
import app.maltese.yuki.domain.agent.ContextHistoryPage;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRangeBounds;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.CoreMemoryEntry;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.CoreMemoryRevision;
import app.maltese.yuki.domain.memory.GraphEdge;
import app.maltese.yuki.domain.memory.GraphEntity;
import app.maltese.yuki.domain.memory.GraphEpisode;
import app.maltese.yuki.domain.memory.GraphInvalidateResult;
import app.maltese.yuki.domain.memory.GraphSearchResult;
import app.maltese.yuki.domain.memory.GraphUpsertResult;
import app.maltese.yuki.domain.memory.MemoryGraphPort;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.execution.subagent.SpawnSubagentTool;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MemoryToolsTest {

    @Test
    void memoryV2ToolsEnforceSubAgentBoundariesInjectAnchorsAndRecallProgressively() {
        UUID uid = UUID.randomUUID();
        UUID aid = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-23T12:00:00Z");

        CoreMemoryRepository coreRepo = mock(CoreMemoryRepository.class);
        when(coreRepo.upsertEntry(eq(uid), eq(aid), eq("prefs"), eq(""), eq("theme"), eq("sky-blue"),
                eq(CoreMemoryAuthor.MAIN_AGENT), eq(runId), eq(1)))
                .thenReturn(new CoreMemoryEntry(UUID.randomUUID(), uid, aid, UUID.randomUUID(),
                        "theme", "sky-blue", 7L, CoreMemoryAuthor.MAIN_AGENT, now));
        when(coreRepo.deleteEntryByKey(eq(uid), eq(aid), eq("prefs"), eq("theme"),
                eq(CoreMemoryAuthor.MAIN_AGENT), eq(runId), eq(1)))
                .thenReturn(Optional.of(new CoreMemoryRevision(8L, uid, aid, "prefs", "theme",
                        "delete", "", runId, 1, CoreMemoryAuthor.MAIN_AGENT, now)));

        MemoryGraphPort graphPort = mock(MemoryGraphPort.class);
        when(graphPort.isEnabled()).thenReturn(true);
        GraphEntity shanghai = new GraphEntity(
                UUID.randomUUID(), uid, aid, "上海", "上海", "location",
                List.of("Shanghai"), List.of("shanghai"), List.of("cn-east"), "City", now, now);
        GraphEdge edge = new GraphEdge(
                UUID.randomUUID(), uid, aid, UUID.randomUUID(), "王明", shanghai.id(), "上海",
                "located_in", "王明在上海", now, null, now, null, "", runId, 2, 105L);
        GraphEpisode ep = new GraphEpisode(
                UUID.randomUUID(), uid, aid, "上海排错", "排查 502",
                now, now, 2, 100L, 105L, null, null, List.of(runId.toString()), List.of("上海"));

        when(graphPort.search(eq(uid), eq(aid), any()))
                .thenReturn(new GraphSearchResult(List.of(shanghai), List.of(edge), List.of(ep)));
        when(graphPort.upsertFacts(eq(uid), eq(aid), any(), eq(runId), eq(2), eq(105L)))
                .thenReturn(new GraphUpsertResult(List.of(shanghai), List.of(edge), 0));
        when(graphPort.invalidate(eq(uid), eq(aid), any()))
                .thenReturn(new GraphInvalidateResult(1, 0));
        when(graphPort.recordEpisode(eq(uid), eq(aid), any()))
                .thenReturn(ep);

        String longToolOutput = "prefix-".repeat(20) + "Asia/Shanghai error=502 " + "z".repeat(800);
        ContextItem fcItem = new ContextItem(101L, uid, aid, runId, 2, 1, ContextItemType.FUNCTION_CALL,
                null, null, "{\"type\":\"function_call\",\"call_id\":\"c1\",\"name\":\"run_code\",\"arguments\":\"{}\"}",
                "run_code {}", 10, now);
        ContextItem fcoItem = new ContextItem(102L, uid, aid, runId, 2, 1, ContextItemType.FUNCTION_CALL_OUTPUT,
                null, null, "{\"type\":\"function_call_output\",\"call_id\":\"c1\",\"output\":\"" + longToolOutput + "\"}",
                longToolOutput, 200, now);

        ContextRepository ctxRepo = mock(ContextRepository.class);
        when(ctxRepo.findLatestItemId(uid, aid, 2)).thenReturn(Optional.of(105L));
        when(ctxRepo.findRunItemRange(uid, aid, runId)).thenReturn(Optional.of(new ContextRangeBounds(2, 100L, 105L)));
        when(ctxRepo.fetchHistory(uid, aid, 2, 100L, 105L, null, null, 20))
                .thenReturn(new ContextHistoryPage(List.of(fcItem, fcoItem), null, false));
        when(ctxRepo.findById(uid, aid, 102L)).thenReturn(Optional.of(fcoItem));
        when(ctxRepo.grepItems(eq(uid), eq(aid), any(ContextGrepRequest.class))).thenReturn(List.of(fcoItem));

        ObjectMapper mapper = new ObjectMapper();
        DefaultToolRegistry registry = new DefaultToolRegistry();
        MemoryTools.registerAll(registry, coreRepo, graphPort, ctxRepo, mapper);
        registry.register(new SpawnSubagentTool(mapper));
        DefaultToolDispatcher dispatcher = new DefaultToolDispatcher(registry, null, null, null, mapper);

        ToolExecContext mainCtx = new ToolExecContext(uid, aid, runId, runId, 0, 2, 1, UUID.randomUUID(), "main", "goal");
        ToolExecContext subCtx = new ToolExecContext(uid, aid, runId, UUID.randomUUID(), 1, 2, 1, UUID.randomUUID(), "researcher", "sub");

        // 1. Main assistant can mutate L1 and L2 graph memory
        assertThat(dispatcher.execute(mainCtx, "core_memory_upsert",
                "{\"section\":\"prefs\",\"key\":\"theme\",\"content\":\"sky-blue\"}", 0).error()).isFalse();
        assertThat(dispatcher.execute(mainCtx, "core_memory_delete",
                "{\"section\":\"prefs\",\"key\":\"theme\"}", 1).error()).isFalse();

        ToolResult upsertRes = dispatcher.execute(mainCtx, "memory_graph_upsert",
                "{\"facts\":[{\"subject\":\"王明\",\"predicate\":\"located_in\",\"object\":\"上海\",\"fact\":\"王明在上海\"}]}", 2);
        assertThat(upsertRes.error()).isFalse();
        assertThat(upsertRes.output()).contains("\"sourceItemId\":105");
        verify(graphPort).upsertFacts(eq(uid), eq(aid), any(), eq(runId), eq(2), eq(105L));

        ToolResult invRes = dispatcher.execute(mainCtx, "memory_graph_invalidate",
                "{\"edgeIds\":[\"" + edge.id() + "\"],\"reason\":\"moved\"}", 3);
        assertThat(invRes.error()).isFalse();
        assertThat(invRes.output()).contains("\"invalidatedEdgeCount\":1");

        ToolResult epRes = dispatcher.execute(mainCtx, "memory_record_episode",
                "{\"title\":\"上海排错\",\"summary\":\"排查 502\",\"mentionedEntities\":[\"上海\"]}", 4);
        assertThat(epRes.error()).isFalse();
        assertThat(epRes.output()).contains("\"startItemId\":100").contains("\"endItemId\":105");

        // 2. Sub-agent is hard-blocked from all memory write tools
        assertThat(dispatcher.execute(subCtx, "core_memory_upsert",
                "{\"section\":\"prefs\",\"key\":\"theme\",\"content\":\"dark\"}", 0).error()).isTrue();
        assertThat(dispatcher.execute(subCtx, "core_memory_delete",
                "{\"section\":\"prefs\",\"key\":\"theme\"}", 1).error()).isTrue();
        assertThat(dispatcher.execute(subCtx, "memory_graph_upsert",
                "{\"facts\":[{\"subject\":\"a\",\"predicate\":\"p\",\"object\":\"b\",\"fact\":\"f\"}]}", 2).error()).isTrue();
        assertThat(dispatcher.execute(subCtx, "memory_graph_invalidate",
                "{\"reason\":\"x\"}", 3).error()).isTrue();
        assertThat(dispatcher.execute(subCtx, "memory_record_episode",
                "{\"title\":\"t\",\"summary\":\"s\"}", 4).error()).isTrue();

        // SpawnSubagentTool also blocks forbidden memory write tools in allowedTools
        ToolResult badSpawn = dispatcher.execute(mainCtx, "spawn_subagent",
                "{\"tasks\":[{\"goal\":\"write\",\"allowedTools\":[\"memory_graph_upsert\"]}]}", 5);
        assertThat(badSpawn.error()).isTrue();

        // 3. Sub-agent CAN use all 4 read tools (graph search + 3 progressive context recall tools)
        ToolResult graphSearch = dispatcher.execute(subCtx, "memory_graph_search",
                "{\"query\":\"shanghai\",\"hops\":2}", 6);
        assertThat(graphSearch.error()).isFalse();
        assertThat(graphSearch.output()).contains("王明在上海").contains("上海排错");

        ToolResult histFetch = dispatcher.execute(subCtx, "context_history_fetch",
                "{\"epoch\":2,\"startItemId\":100,\"endItemId\":105}", 7);
        assertThat(histFetch.error()).isFalse();
        assertThat(histFetch.output()).contains("\"truncated\":true").contains("\"toolName\":\"run_code\"");

        ToolResult itemRead = dispatcher.execute(subCtx, "context_item_read",
                "{\"itemId\":102,\"keyword\":\"error=502\",\"limit\":120}", 8);
        assertThat(itemRead.error()).isFalse();
        assertThat(itemRead.output()).contains("Asia/Shanghai error=502").contains("\"hasMore\":true");

        ToolResult grepRes = dispatcher.execute(subCtx, "context_grep",
                "{\"patterns\":[\"上海\",\"shanghai\"],\"toolName\":\"run_code\"}", 9);
        assertThat(grepRes.error()).isFalse();
        assertThat(grepRes.output()).contains("\"itemId\":102").contains("Asia/Shanghai error=502");
    }
}
