import { describe, expect, it } from 'vitest';
import {
  isSafeHttpUrl,
  parseInlineTokens,
  parseMarkdownBlocks,
  parsePlainLinks,
} from '../src/markdown/parser.ts';

describe('shared markdown parser', () => {
  it('parses fenced code, headings, lists, quotes, rules, and tables', () => {
    const md = [
      '# Title',
      '',
      '> quoted line',
      '',
      '- item one',
      '  - nested item',
      '',
      '```ts',
      'const x = 1;',
      '```',
      '',
      '| A | B |',
      '| :-- | --: |',
      '| 1 | 2 |',
    ].join('\n');

    const blocks = parseMarkdownBlocks(md);
    expect(blocks.map((b) => b.type)).toEqual(['heading', 'quote', 'list', 'code', 'table']);
    expect(blocks[2]).toEqual({
      type: 'list',
      ordered: false,
      items: [
        { marker: '•', indent: 0, text: 'item one' },
        { marker: '•', indent: 1, text: 'nested item' },
      ],
    });
    expect(blocks[4]).toEqual({
      type: 'table',
      headers: ['A', 'B'],
      alignments: ['left', 'right'],
      rows: [['1', '2']],
    });
  });

  it('preserves snake_case while formatting emphasis and trimming URL punctuation', () => {
    const tokens = parseInlineTokens('Use `foo_bar` and snake_case_name with **bold** (https://example.com/a(1)).');
    expect(tokens.some((t) => t.type === 'code' && t.text === 'foo_bar')).toBe(true);
    expect(tokens.some((t) => t.type === 'bold')).toBe(true);
    expect(tokens.some((t) => t.type === 'italic')).toBe(false);
    expect(tokens.find((t) => t.type === 'link')).toEqual({
      type: 'link',
      label: 'https://example.com/a(1)',
      url: 'https://example.com/a(1)',
    });
  });

  it('extracts bare links in plain text and checks safe protocols', () => {
    const tokens = parsePlainLinks('Visit https://yuki.app/docs。');
    expect(tokens).toEqual([
      { type: 'text', text: 'Visit ' },
      { type: 'link', label: 'https://yuki.app/docs', url: 'https://yuki.app/docs' },
      { type: 'text', text: '。' },
    ]);
    expect(isSafeHttpUrl('https://yuki.app')).toBe(true);
    expect(isSafeHttpUrl('mailto:hi@yuki.app')).toBe(true);
    expect(isSafeHttpUrl('javascript:alert(1)')).toBe(false);
  });
});
