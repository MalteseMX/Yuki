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

describe('Workbench canvas store', () => {
  it('manages active conversation, resizable workspace canvas, dialogs, and SSE revisions', () => {
    const store = useWorkbenchStore.getState();
    store.selectConversation('conv-1');
    expect(useWorkbenchStore.getState().activeConversationId).toBe('conv-1');

    store.openWorkspaceFile('daily-planner/weekly-plan.md');
    expect(useWorkbenchStore.getState().workspaceOpen).toBe(true);
    expect(useWorkbenchStore.getState().activeFilePath).toBe('daily-planner/weekly-plan.md');

    store.setWorkspaceWidth(1200);
    expect(useWorkbenchStore.getState().workspaceWidth).toBe(820);

    store.notifyWorkspaceChanged(['daily-planner/weekly-plan.md']);
    expect(useWorkbenchStore.getState().workspaceRevision).toBeGreaterThan(0);
    expect(useWorkbenchStore.getState().lastChangedPaths).toEqual(['daily-planner/weekly-plan.md']);
  });
});
