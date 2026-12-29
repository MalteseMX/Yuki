const CJK_RE = /[\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uac00-\ud7af]/;

export function hasCjkCharacters(query: string): boolean {
  return CJK_RE.test(query);
}

export function buildFts5Query(raw: string): string | null {
  const trimmed = raw.trim();
  if (!trimmed || hasCjkCharacters(trimmed)) return null;
  const tokens = trimmed
    .split(/\s+/)
    .map((tok) => tok.replace(/[^a-zA-Z0-9_@.-]+/g, ''))
    .filter((tok) => tok.length > 0);
  if (tokens.length === 0) return null;
  return tokens.map((tok) => `"${tok.replace(/"/g, '""')}"*`).join(' ');
}

export function escapeSqlLikePattern(raw: string): string {
  return raw.replace(/[\\%_]/g, (ch) => `\\${ch}`);
}

export function extractSearchSnippet(text: string, query: string, maxLength = 96): string {
  const flat = text.replace(/\s+/g, ' ').trim();
  if (!flat) return '';
  if (flat.length <= maxLength) return flat;

  const q = query.trim().toLowerCase();
  const idx = q ? flat.toLowerCase().indexOf(q) : -1;
  if (idx < 0) {
    return `${flat.slice(0, maxLength - 1)}…`;
  }

  const half = Math.floor((maxLength - q.length) / 2);
  let start = Math.max(0, idx - Math.max(12, half));
  let end = Math.min(flat.length, start + maxLength);
  if (end - start < maxLength) {
    start = Math.max(0, end - maxLength);
  }
  const prefix = start > 0 ? '…' : '';
  const suffix = end < flat.length ? '…' : '';
  return `${prefix}${flat.slice(start, end)}${suffix}`;
}
