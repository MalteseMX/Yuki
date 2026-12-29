export type MarkdownBlock =
  | { type: 'code'; lang: string; code: string }
  | { type: 'heading'; level: 1 | 2 | 3 | 4; text: string }
  | { type: 'quote'; text: string }
  | { type: 'rule' }
  | {
      type: 'list';
      ordered: boolean;
      items: { marker: string; indent: number; text: string }[];
    }
  | {
      type: 'table';
      headers: string[];
      alignments: ('left' | 'center' | 'right')[];
      rows: string[][];
    }
  | { type: 'paragraph'; text: string };

export type InlineToken =
  | { type: 'text'; text: string }
  | { type: 'code'; text: string }
  | { type: 'bold'; children: InlineToken[] }
  | { type: 'italic'; children: InlineToken[] }
  | { type: 'bold-italic'; children: InlineToken[] }
  | { type: 'strike'; children: InlineToken[] }
  | { type: 'link'; label: string; url: string };

const FENCE_OPEN_RE = /^\s*(`{3,}|~{3,})\s*([^\s`~]*)\s*$/;
const HEADING_RE = /^(#{1,4})\s+(.+?)\s*#*$/;
const RULE_RE = /^\s*(?:[-*_]\s*){3,}$/;
const QUOTE_RE = /^\s*>\s?(.*)$/;
const UNORDERED_RE = /^(\s*)[-*+]\s+(.+)$/;
const ORDERED_RE = /^(\s*)(\d+)\.\s+(.+)$/;
const TABLE_SEP_RE = /^\s*\|?(?:\s*:?-{2,}:?\s*\|)+\s*:?-{2,}:?\s*\|?\s*$/;

function splitTableRow(line: string): string[] {
  const trimmed = line.trim().replace(/^\|/, '').replace(/\|$/, '');
  return trimmed.split('|').map((cell) => cell.trim());
}

function parseTableAlignments(line: string): ('left' | 'center' | 'right')[] {
  return splitTableRow(line).map((cell) => {
    const left = cell.startsWith(':');
    const right = cell.endsWith(':');
    if (left && right) return 'center';
    if (right) return 'right';
    return 'left';
  });
}

function isTableStart(lines: string[], idx: number): boolean {
  if (idx + 1 >= lines.length) return false;
  const header = lines[idx];
  const sep = lines[idx + 1];
  if (!header.includes('|') || !TABLE_SEP_RE.test(sep)) return false;
  return splitTableRow(header).length >= 2;
}

function isSpecialLine(line: string): boolean {
  return (
    FENCE_OPEN_RE.test(line) ||
    HEADING_RE.test(line) ||
    QUOTE_RE.test(line) ||
    UNORDERED_RE.test(line) ||
    ORDERED_RE.test(line) ||
    RULE_RE.test(line)
  );
}

export function parseMarkdownBlocks(raw: string): MarkdownBlock[] {
  const lines = raw.replace(/\r\n?/g, '\n').split('\n');
  const blocks: MarkdownBlock[] = [];
  let i = 0;

  while (i < lines.length) {
    const line = lines[i];

    if (line.trim() === '') {
      i += 1;
      continue;
    }

    const fenceMatch = line.match(FENCE_OPEN_RE);
    if (fenceMatch) {
      const fenceChar = fenceMatch[1][0];
      const fenceLen = fenceMatch[1].length;
      const lang = fenceMatch[2]?.trim() ?? '';
      const closeRe = new RegExp(`^\\s*${fenceChar}{${fenceLen},}\\s*$`);
      const codeLines: string[] = [];
      i += 1;
      while (i < lines.length && !closeRe.test(lines[i])) {
        codeLines.push(lines[i]);
        i += 1;
      }
      if (i < lines.length && closeRe.test(lines[i])) {
        i += 1;
      }
      blocks.push({ type: 'code', lang, code: codeLines.join('\n') });
      continue;
    }

    const headingMatch = line.match(HEADING_RE);
    if (headingMatch) {
      const level = Math.min(4, Math.max(1, headingMatch[1].length)) as 1 | 2 | 3 | 4;
      blocks.push({ type: 'heading', level, text: headingMatch[2].trim() });
      i += 1;
      continue;
    }

    if (QUOTE_RE.test(line)) {
      const quoteLines: string[] = [];
      while (i < lines.length) {
        const qm = lines[i].match(QUOTE_RE);
        if (!qm) break;
        quoteLines.push(qm[1]);
        i += 1;
      }
      blocks.push({ type: 'quote', text: quoteLines.join('\n').trim() });
      continue;
    }

    if (UNORDERED_RE.test(line) && !RULE_RE.test(line)) {
      const items: { marker: string; indent: number; text: string }[] = [];
      while (i < lines.length) {
        const um = lines[i].match(UNORDERED_RE);
        if (!um || RULE_RE.test(lines[i])) break;
        items.push({
          marker: '•',
          indent: Math.min(2, Math.floor(um[1].length / 2)),
          text: um[2].trim(),
        });
        i += 1;
      }
      blocks.push({ type: 'list', ordered: false, items });
      continue;
    }

    if (ORDERED_RE.test(line)) {
      const items: { marker: string; indent: number; text: string }[] = [];
      while (i < lines.length) {
        const om = lines[i].match(ORDERED_RE);
        if (!om) break;
        items.push({
          marker: `${om[2]}.`,
          indent: Math.min(2, Math.floor(om[1].length / 2)),
          text: om[3].trim(),
        });
        i += 1;
      }
      blocks.push({ type: 'list', ordered: true, items });
      continue;
    }

    if (RULE_RE.test(line)) {
      blocks.push({ type: 'rule' });
      i += 1;
      continue;
    }

    if (isTableStart(lines, i)) {
      const headers = splitTableRow(lines[i]);
      const alignments = parseTableAlignments(lines[i + 1]);
      i += 2;
      const rows: string[][] = [];
      while (
        i < lines.length &&
        lines[i].trim() !== '' &&
        lines[i].includes('|') &&
        !isSpecialLine(lines[i])
      ) {
        rows.push(splitTableRow(lines[i]));
        i += 1;
      }
      blocks.push({ type: 'table', headers, alignments, rows });
      continue;
    }

    const paraLines: string[] = [line];
    i += 1;
    while (
      i < lines.length &&
      lines[i].trim() !== '' &&
      !isSpecialLine(lines[i]) &&
      !isTableStart(lines, i)
    ) {
      paraLines.push(lines[i]);
      i += 1;
    }
    blocks.push({ type: 'paragraph', text: paraLines.join('\n') });
  }

  return blocks;
}

const TRAILING_PUNCT_RE = /[.,;:!?'"，。；：！？、》」』】）]+$/;
const INLINE_TRIGGER_RE =
  /`[^`\n]+`|\[[^\]]+\]\((?:https?:\/\/[^\s)]+|mailto:[^\s)]+)\)|https?:\/\/[^\s<>[\]{}"'「」『』（）【】《》，。！？；：、]+|\*\*\*[^*\n]+?\*\*\*|\*\*[^*\n]+?\*\*|~~[^~\n]+?~~|__[^_\n]+?__|\*[^*\n]+?\*|_[^_\n]+?_/;
const BARE_URL_RE = /https?:\/\/[^\s<>[\]{}"'「」『』（）【】《》，。！？；：、]+/g;

function trimTrailingUrlPunctuation(rawUrl: string): { url: string; trailing: string } {
  let url = rawUrl;
  let trailing = '';

  const punctMatch = url.match(TRAILING_PUNCT_RE);
  if (punctMatch) {
    trailing = punctMatch[0] + trailing;
    url = url.slice(0, -punctMatch[0].length);
  }

  while (url.endsWith(')')) {
    const opens = (url.match(/\(/g) ?? []).length;
    const closes = (url.match(/\)/g) ?? []).length;
    if (closes > opens) {
      url = url.slice(0, -1);
      trailing = ')' + trailing;
    } else {
      break;
    }
  }

  return { url, trailing };
}

function isWordBoundaryBefore(text: string, idx: number): boolean {
  if (idx <= 0) return true;
  return !/[A-Za-z0-9]/.test(text[idx - 1]);
}

function isWordBoundaryAfter(text: string, idxAfter: number): boolean {
  if (idxAfter >= text.length) return true;
  return !/[A-Za-z0-9]/.test(text[idxAfter]);
}

export function parseInlineTokens(text: string, depth = 0): InlineToken[] {
  if (!text || depth > 4) {
    return text ? [{ type: 'text', text }] : [];
  }

  const tokens: InlineToken[] = [];
  let cursor = 0;

  while (cursor < text.length) {
    const slice = text.slice(cursor);
    const match = slice.match(INLINE_TRIGGER_RE);
    if (!match || match.index === undefined) {
      tokens.push({ type: 'text', text: slice });
      break;
    }

    const absStart = cursor + match.index;
    const raw = match[0];
    const absEnd = absStart + raw.length;

    if (match.index > 0) {
      tokens.push({ type: 'text', text: slice.slice(0, match.index) });
    }

    if (raw.startsWith('`') && raw.endsWith('`') && raw.length >= 3) {
      tokens.push({ type: 'code', text: raw.slice(1, -1) });
      cursor = absEnd;
      continue;
    }

    if (raw.startsWith('[')) {
      const linkMatch = raw.match(/^\[([^\]]+)\]\((https?:\/\/[^\s)]+|mailto:[^\s)]+)\)$/);
      if (linkMatch) {
        tokens.push({ type: 'link', label: linkMatch[1], url: linkMatch[2] });
        cursor = absEnd;
        continue;
      }
    }

    if (raw.startsWith('http://') || raw.startsWith('https://')) {
      const { url, trailing } = trimTrailingUrlPunctuation(raw);
      if (url.length > 8) {
        tokens.push({ type: 'link', label: url, url });
        if (trailing) {
          tokens.push({ type: 'text', text: trailing });
        }
        cursor = absEnd;
        continue;
      }
    }

    if (raw.startsWith('***') && raw.endsWith('***') && raw.length > 6) {
      tokens.push({
        type: 'bold-italic',
        children: parseInlineTokens(raw.slice(3, -3), depth + 1),
      });
      cursor = absEnd;
      continue;
    }

    if (raw.startsWith('**') && raw.endsWith('**') && raw.length > 4) {
      tokens.push({
        type: 'bold',
        children: parseInlineTokens(raw.slice(2, -2), depth + 1),
      });
      cursor = absEnd;
      continue;
    }

    if (raw.startsWith('__') && raw.endsWith('__') && raw.length > 4) {
      if (isWordBoundaryBefore(text, absStart) && isWordBoundaryAfter(text, absEnd)) {
        tokens.push({
          type: 'bold',
          children: parseInlineTokens(raw.slice(2, -2), depth + 1),
        });
        cursor = absEnd;
        continue;
      }
      tokens.push({ type: 'text', text: raw[0] });
      cursor = absStart + 1;
      continue;
    }

    if (raw.startsWith('~~') && raw.endsWith('~~') && raw.length > 4) {
      tokens.push({
        type: 'strike',
        children: parseInlineTokens(raw.slice(2, -2), depth + 1),
      });
      cursor = absEnd;
      continue;
    }

    if (raw.startsWith('*') && raw.endsWith('*') && raw.length > 2) {
      const inner = raw.slice(1, -1);
      if (inner.trim().length > 0 && !inner.startsWith(' ') && !inner.endsWith(' ')) {
        tokens.push({
          type: 'italic',
          children: parseInlineTokens(inner, depth + 1),
        });
        cursor = absEnd;
        continue;
      }
      tokens.push({ type: 'text', text: raw[0] });
      cursor = absStart + 1;
      continue;
    }

    if (raw.startsWith('_') && raw.endsWith('_') && raw.length > 2) {
      const inner = raw.slice(1, -1);
      if (
        inner.trim().length > 0 &&
        !inner.startsWith(' ') &&
        !inner.endsWith(' ') &&
        isWordBoundaryBefore(text, absStart) &&
        isWordBoundaryAfter(text, absEnd)
      ) {
        tokens.push({
          type: 'italic',
          children: parseInlineTokens(inner, depth + 1),
        });
        cursor = absEnd;
        continue;
      }
      tokens.push({ type: 'text', text: raw[0] });
      cursor = absStart + 1;
      continue;
    }

    tokens.push({ type: 'text', text: raw });
    cursor = absEnd;
  }

  return tokens;
}

export function parsePlainLinks(text: string): InlineToken[] {
  const tokens: InlineToken[] = [];
  let lastIndex = 0;

  for (const match of text.matchAll(BARE_URL_RE)) {
    const start = match.index ?? 0;
    const raw = match[0];
    if (start > lastIndex) {
      tokens.push({ type: 'text', text: text.slice(lastIndex, start) });
    }
    const { url, trailing } = trimTrailingUrlPunctuation(raw);
    if (url.length > 8) {
      tokens.push({ type: 'link', label: url, url });
      if (trailing) {
        tokens.push({ type: 'text', text: trailing });
      }
    } else {
      tokens.push({ type: 'text', text: raw });
    }
    lastIndex = start + raw.length;
  }

  if (lastIndex < text.length) {
    tokens.push({ type: 'text', text: text.slice(lastIndex) });
  }

  return tokens;
}

export function isSafeHttpUrl(raw: string): boolean {
  try {
    const parsed = new URL(raw);
    return parsed.protocol === 'http:' || parsed.protocol === 'https:' || parsed.protocol === 'mailto:';
  } catch {
    return false;
  }
}
