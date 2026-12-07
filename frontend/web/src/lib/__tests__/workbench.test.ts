import { describe, expect, it } from 'vitest';
import { parseCsv } from '@/lib/csv';
import { parseSseChunk, type SseFrame } from '@/lib/sse';
import { useWorkbenchStore } from '@/store/workbenchStore';

describe('SSE incremental frame parser', () => {
  it('reassembles split chunks, skips keepalive comments, and preserves event IDs', () => {
    const frames: SseFrame[] = [];
    let buf = '';
    buf = parseSseChunk(buf, ': keepalive\n\nid: 1700-0\nevent: run.message.delta\ndata: {"del', (f) =>
      frames.push(f),
    );
    expect(frames).toHaveLength(0);

    buf = parseSseChunk(
      buf,
      'ta":"Hello "}\n\nid: 1700-1\nevent: run.completed\ndata: {"status":"completed"}\n\n',
      (f) => frames.push(f),
    );
    expect(buf).toBe('');
    expect(frames).toEqual([
      { id: '1700-0', event: 'run.message.delta', data: '{"delta":"Hello "}' },
      { id: '1700-1', event: 'run.completed', data: '{"status":"completed"}' },
    ]);
  });
});

describe('CSV parser', () => {
  it('handles quoted commas, escaped quotes, and CRLF line endings', () => {
    const rows = parseCsv('Title,Author,Notes\r\n"Designing, Data","Kleppmann","Uses ""DDIA"""\r\n');
    expect(rows).toEqual([
      ['Title', 'Author', 'Notes'],
      ['Designing, Data', 'Kleppmann', 'Uses "DDIA"'],
    ]);
  });
});

describe('Workbench multi-tab store', () => {
  it('opens conversation/file tabs, supports back/forward history, and tracks SSE revisions', () => {
    const store = useWorkbenchStore.getState();
    store.openConversationTab('conv-1', 'Plan week');
    store.openFileTab('daily-planner/weekly-plan.md');
    expect(useWorkbenchStore.getState().tabs.map((t) => t.kind)).toEqual(['chat', 'file']);
    expect(useWorkbenchStore.getState().activeTabId).toBe('file:daily-planner/weekly-plan.md');

    useWorkbenchStore.getState().goBack();
    expect(useWorkbenchStore.getState().activeTabId).toBe('chat:conv-1');

    useWorkbenchStore.getState().goForward();
    expect(useWorkbenchStore.getState().activeTabId).toBe('file:daily-planner/weekly-plan.md');

    useWorkbenchStore.getState().notifyWorkspaceChanged(['daily-planner/weekly-plan.md']);
    expect(useWorkbenchStore.getState().workspaceRevision).toBeGreaterThan(0);
    expect(useWorkbenchStore.getState().lastChangedPaths).toEqual(['daily-planner/weekly-plan.md']);
  });
});
