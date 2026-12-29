import { describe, expect, it } from 'vitest';
import {
  buildCronExpression,
  chatSyncCursor,
  computeBubbleImageFrame,
  concentric,
  extractSearchSnippet,
  formatApprovalArguments,
  formatAssistantLiveStatus,
  formatUsdMicros,
  isRetryableSendError,
  mergeMessages,
  normalizeApiBaseUrl,
  normalizeApprovalEvent,
  parseCronToPicker,
  parseInlineTokens,
  parseMarkdownBlocks,
  resolveAppLanguage,
  translate,
  type Message,
} from '../src/index.ts';

describe('@yuki/core', () => {
  it('computes concentric radii cleanly', () => {
    expect(concentric(24, 14)).toBe(10);
    expect(concentric(28, 16)).toBe(12);
    expect(concentric(10, 12)).toBe(4);
  });

  it('normalizes server URLs and strips trailing /api/v1', () => {
    expect(normalizeApiBaseUrl('http://192.168.1.2:8080/api/v1/')).toEqual({
      ok: true,
      url: 'http://192.168.1.2:8080',
    });
    expect(normalizeApiBaseUrl('not-a-url').ok).toBe(false);
  });

  it('resolves languages including zh-Hans and zh-Hant', () => {
    expect(resolveAppLanguage(['zh-TW'])).toBe('zh-TW');
    expect(resolveAppLanguage(['zh-CN'])).toBe('zh-CN');
    expect(resolveAppLanguage(['ja-JP'])).toBe('ja');
    expect(resolveAppLanguage(['xx'])).toBe('en');
  });

  it('builds and parses cron expressions', () => {
    const cron = buildCronExpression('weekly', 9, 30, [1, 3, 5], 1);
    expect(cron).toBe('30 9 * * 1,3,5');
    expect(parseCronToPicker(cron)).toEqual({
      frequency: 'weekly',
      hour: 9,
      minute: 30,
      weekdays: [1, 3, 5],
      dayOfMonth: 1,
    });
  });

  it('formats USD micros without precision loss', () => {
    expect(formatUsdMicros(10_000_000)).toBe('$10.00');
    expect(formatUsdMicros(1200)).toBe('$0.0012');
    expect(formatUsdMicros(-250_000)).toBe('-$0.25');
  });

  it('merges messages and computes delta sync cursor', () => {
    const m1 = { id: '1', seq: 1, createdAt: '2026-01-01T00:00:00Z' } as Message;
    const m2 = { id: '2', seq: 2, createdAt: '2026-01-01T00:01:00Z' } as Message;
    const m5 = { id: '5', seq: 5, createdAt: '2026-01-01T00:05:00Z' } as Message;
    const merged = mergeMessages([m2], [m1, m5]);
    expect(merged.map((m) => m.seq)).toEqual([1, 2, 5]);
    expect(chatSyncCursor(merged, 5)).toBe(2);
  });

  it('classifies retryable send errors accurately', () => {
    expect(isRetryableSendError({ status: 0 })).toBe(true);
    expect(isRetryableSendError({ status: 503 })).toBe(true);
    expect(isRetryableSendError({ status: 402 })).toBe(false);
    expect(isRetryableSendError({ status: 400 })).toBe(false);
  });

  it('parses markdown blocks and inline tokens', () => {
    const blocks = parseMarkdownBlocks('# Hello\n\n```ts\nconst x = 1;\n```\n\n**bold** [link](https://example.com)');
    expect(blocks.map((b) => b.type)).toEqual(['heading', 'code', 'paragraph']);
    const inline = parseInlineTokens('**bold** and `code`');
    expect(inline.some((t) => t.type === 'bold')).toBe(true);
    expect(inline.some((t) => t.type === 'code')).toBe(true);
  });

  it('computes image frames and search snippets', () => {
    expect(computeBubbleImageFrame(1600, 900)).toEqual({ width: 236, height: 133 });
    expect(extractSearchSnippet('hello world from yuki search engine', 'yuki', 20)).toContain('yuki');
  });

  it('maps real built-in tools to live status labels', () => {
    expect(formatAssistantLiveStatus('running_tool', 'browser_navigate', translate)).toBe(
      translate('chat.researching'),
    );
    expect(formatAssistantLiveStatus('running_tool', 'memory_graph_search', translate)).toBe(
      translate('chat.organizing'),
    );
    expect(formatAssistantLiveStatus('running_tool', 'run_code', translate)).toBe(
      translate('chat.working'),
    );
    expect(formatAssistantLiveStatus('running_tool', 'workspace_write', translate)).toBe(
      translate('chat.working'),
    );
    expect(formatAssistantLiveStatus('running_tool', 'mcp_github_issue', translate)).toBe(
      translate('chat.usingMcp'),
    );
  });

  it('normalizes WS approval.requested and REST ToolApproval payloads', () => {
    const fromWs = normalizeApprovalEvent(
      {
        approvalId: 'apr-1',
        runId: 'run-1',
        toolName: 'workspace_delete',
        riskLevel: 'high',
        userSummary: 'Delete workspace file',
        reason: 'Irreversible delete',
      },
      'asst-1',
    );
    expect(fromWs).toMatchObject({
      id: 'apr-1',
      assistantId: 'asst-1',
      toolName: 'workspace_delete',
      userSummary: 'Delete workspace file',
      status: 'pending',
    });

    const fromRest = normalizeApprovalEvent({
      id: 'apr-2',
      assistantId: 'asst-2',
      runId: 'run-2',
      toolName: 'sandbox_shell',
      arguments: { command: 'rm -rf tmp' },
      status: 'pending',
    });
    expect(fromRest?.id).toBe('apr-2');
    expect(fromRest ? formatApprovalArguments(fromRest) : null).toContain('"command": "rm -rf tmp"');
  });
});
