import * as Clipboard from 'expo-clipboard';
import * as WebBrowser from 'expo-web-browser';
import { memo, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Linking, Platform, ScrollView, StyleSheet, useWindowDimensions, View } from 'react-native';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { hapticSuccess, hapticTap } from '@/lib/haptics';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii, Typography, type AppPalette } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

const CODE_BLOCK_RADIUS = concentric(Radii.bubble, 10);
const MIN_CODE_BLOCK_WIDTH = 200;
const CODE_BLOCK_HORIZONTAL_INSET = 40;
const MONO_FONT = Platform.select({
  ios: 'Menlo',
  android: 'monospace',
  default: 'monospace',
});

type MarkdownBlock =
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

type InlineToken =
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
const TABLE_SEP_RE = /^\s*\|?(?:\s*:?-{3,}:?\s*\|)+\s*:?-{3,}:?\s*\|?\s*$/;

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

function parseMarkdownBlocks(raw: string): MarkdownBlock[] {
  const lines = raw.replace(/\r\n?/g, '\n').split('\n');
  const blocks: MarkdownBlock[] = [];
  let i = 0;

  while (i < lines.length) {
    const line = lines[i];

    if (line.trim() === '') {
      i += 1;
      continue;
    }

    // Fenced code block (``` or ~~~)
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
      blocks.push({
        type: 'code',
        lang,
        code: codeLines.join('\n'),
      });
      continue;
    }

    // Heading (# .. ####)
    const headingMatch = line.match(HEADING_RE);
    if (headingMatch) {
      const level = Math.min(4, Math.max(1, headingMatch[1].length)) as 1 | 2 | 3 | 4;
      blocks.push({ type: 'heading', level, text: headingMatch[2].trim() });
      i += 1;
      continue;
    }

    // Blockquote (> ...)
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

    // Unordered list (- / * / +)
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

    // Ordered list (1. 2. ...)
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

    // Horizontal rule (--- / *** / ___)
    if (RULE_RE.test(line)) {
      blocks.push({ type: 'rule' });
      i += 1;
      continue;
    }

    // GFM Markdown table
    if (isTableStart(lines, i)) {
      const headers = splitTableRow(lines[i]);
      const alignments = parseTableAlignments(lines[i + 1]);
      i += 2;
      const rows: string[][] = [];
      while (i < lines.length && lines[i].trim() !== '' && lines[i].includes('|') && !isSpecialLine(lines[i])) {
        rows.push(splitTableRow(lines[i]));
        i += 1;
      }
      blocks.push({ type: 'table', headers, alignments, rows });
      continue;
    }

    // Regular paragraph (group adjacent plain lines)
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

function trimTrailingUrlPunctuation(rawUrl: string): { url: string; trailing: string } {
  let url = rawUrl;
  let trailing = '';

  const punctMatch = url.match(TRAILING_PUNCT_RE);
  if (punctMatch) {
    trailing = punctMatch[0] + trailing;
    url = url.slice(0, -punctMatch[0].length);
  }

  // Strip unmatched closing parentheses at URL end (e.g. "(https://example.com)")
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
  const prev = text[idx - 1];
  return !/[A-Za-z0-9]/.test(prev);
}

function isWordBoundaryAfter(text: string, idxAfter: number): boolean {
  if (idxAfter >= text.length) return true;
  const next = text[idxAfter];
  return !/[A-Za-z0-9]/.test(next);
}

const INLINE_TRIGGER_RE =
  /`[^`\n]+`|\[[^\]]+\]\((?:https?:\/\/[^\s)]+|mailto:[^\s)]+)\)|https?:\/\/[^\s<>[\]{}"'「」『』（）【】《》，。！？；：、]+|\*\*\*[^*\n]+?\*\*\*|\*\*[^*\n]+?\*\*|~~[^~\n]+?~~|__[^_\n]+?__|\*[^*\n]+?\*|_[^_\n]+?_/;

function parseInlineTokens(text: string, depth = 0): InlineToken[] {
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

    // 1. Inline code: `code`
    if (raw.startsWith('`') && raw.endsWith('`') && raw.length >= 3) {
      tokens.push({ type: 'code', text: raw.slice(1, -1) });
      cursor = absEnd;
      continue;
    }

    // 2. Markdown link: [label](url)
    if (raw.startsWith('[')) {
      const linkMatch = raw.match(/^\[([^\]]+)\]\((https?:\/\/[^\s)]+|mailto:[^\s)]+)\)$/);
      if (linkMatch) {
        tokens.push({ type: 'link', label: linkMatch[1], url: linkMatch[2] });
        cursor = absEnd;
        continue;
      }
    }

    // 3. Bare URL: https://...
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

    // 4. Bold + Italic: ***text***
    if (raw.startsWith('***') && raw.endsWith('***') && raw.length > 6) {
      tokens.push({
        type: 'bold-italic',
        children: parseInlineTokens(raw.slice(3, -3), depth + 1),
      });
      cursor = absEnd;
      continue;
    }

    // 5. Bold: **text**
    if (raw.startsWith('**') && raw.endsWith('**') && raw.length > 4) {
      tokens.push({
        type: 'bold',
        children: parseInlineTokens(raw.slice(2, -2), depth + 1),
      });
      cursor = absEnd;
      continue;
    }

    // 6. Bold: __text__ (word-boundary guarded so snake__case stays literal)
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

    // 7. Strikethrough: ~~text~~
    if (raw.startsWith('~~') && raw.endsWith('~~') && raw.length > 4) {
      tokens.push({
        type: 'strike',
        children: parseInlineTokens(raw.slice(2, -2), depth + 1),
      });
      cursor = absEnd;
      continue;
    }

    // 8. Italic: *text*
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

    // 9. Italic: _text_ (word-boundary guarded so snake_case stays literal)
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

    // Fallback: consume matched text literally
    tokens.push({ type: 'text', text: raw });
    cursor = absEnd;
  }

  return tokens;
}

const BARE_URL_RE = /https?:\/\/[^\s<>[\]{}"'「」『』（）【】《》，。！？；：、]+/g;

function parsePlainLinks(text: string): InlineToken[] {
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

function openExternalUrl(url: string): void {
  const normalized = url.trim();
  if (!normalized) return;
  hapticTap();
  if (normalized.startsWith('http://') || normalized.startsWith('https://')) {
    WebBrowser.openBrowserAsync(normalized).catch(() => {
      Linking.openURL(normalized).catch(() => undefined);
    });
    return;
  }
  if (normalized.startsWith('mailto:')) {
    Linking.openURL(normalized).catch(() => undefined);
  }
}

function renderInlineTokens(
  tokens: InlineToken[],
  palette: AppPalette,
  linkColor: string,
  keyPrefix: string,
): ReactNode[] {
  return tokens.map((token, idx) => {
    const key = `${keyPrefix}-${idx}`;
    switch (token.type) {
      case 'text':
        return token.text;
      case 'code':
        return (
          <Text
            key={key}
            style={[
              styles.inlineCode,
              {
                backgroundColor:
                  palette.mode === 'dark' ? 'rgba(255,255,255,0.12)' : 'rgba(118,118,128,0.13)',
                color: palette.text,
              },
            ]}
          >
            {` ${token.text} `}
          </Text>
        );
      case 'bold':
        return (
          <Text key={key} style={styles.bold}>
            {renderInlineTokens(token.children, palette, linkColor, key)}
          </Text>
        );
      case 'italic':
        return (
          <Text key={key} style={styles.italic}>
            {renderInlineTokens(token.children, palette, linkColor, key)}
          </Text>
        );
      case 'bold-italic':
        return (
          <Text key={key} style={styles.boldItalic}>
            {renderInlineTokens(token.children, palette, linkColor, key)}
          </Text>
        );
      case 'strike':
        return (
          <Text key={key} style={styles.strike}>
            {renderInlineTokens(token.children, palette, linkColor, key)}
          </Text>
        );
      case 'link':
        return (
          <Text
            key={key}
            style={[styles.link, { color: linkColor }]}
            onPress={() => openExternalUrl(token.url)}
          >
            {token.label}
          </Text>
        );
    }
  });
}

function CodeBlockCard({
  lang,
  code,
  palette,
  onCopyCode,
}: {
  lang: string;
  code: string;
  palette: AppPalette;
  onCopyCode?: () => void;
}) {
  const { t } = useAppTranslation();
  const [copied, setCopied] = useState(false);
  const { width: windowWidth } = useWindowDimensions();
  const codeBlockWidth = Math.max(
    MIN_CODE_BLOCK_WIDTH,
    Math.floor((windowWidth - 28) * 0.82) - CODE_BLOCK_HORIZONTAL_INSET,
  );
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(() => {
    return () => {
      if (timerRef.current) clearTimeout(timerRef.current);
    };
  }, []);

  const handleCopy = async () => {
    await Clipboard.setStringAsync(code);
    hapticSuccess();
    setCopied(true);
    onCopyCode?.();
    if (timerRef.current) clearTimeout(timerRef.current);
    timerRef.current = setTimeout(() => setCopied(false), 1800);
  };

  const surfaceBg = palette.mode === 'dark' ? '#101013' : palette.canvasBase;
  const headerBg =
    palette.mode === 'dark' ? 'rgba(255, 255, 255, 0.05)' : 'rgba(118, 118, 128, 0.09)';
  const codeColor = palette.mode === 'dark' ? '#F2F2F7' : '#1C1C1E';

  return (
    <View style={[styles.codeBlock, { width: codeBlockWidth, backgroundColor: surfaceBg }]}>
      <View style={[styles.codeHeader, { backgroundColor: headerBg }]}>
        <Text numberOfLines={1} style={[styles.codeLang, { color: palette.textSecondary }]}>
          {lang || t('chat.code')}
        </Text>
        <JellyPressable compact onPress={() => void handleCopy()} haptic="none">
          <View style={styles.copyAction}>
            <AppIcon
              name={copied ? 'check' : 'copy'}
              size={13}
              color={copied ? palette.success : palette.textSecondary}
            />
            <Text
              style={[
                styles.copyLabel,
                { color: copied ? palette.success : palette.textSecondary },
              ]}
            >
              {copied ? t('chat.copied') : t('chat.copy')}
            </Text>
          </View>
        </JellyPressable>
      </View>

      <ScrollView
        horizontal
        nestedScrollEnabled
        showsHorizontalScrollIndicator={false}
        style={styles.codeScroll}
        contentContainerStyle={styles.codeScrollContent}
      >
        <Text selectable style={[styles.codeText, { color: codeColor }]}>
          {code || ' '}
        </Text>
      </ScrollView>
    </View>
  );
}

interface MarkdownTextProps {
  text: string;
  textColor: string;
  onCopyCode?: () => void;
}

/**
 * 轻量纯 React Native 助手消息 Markdown 渲染器（全量基于 `<AppText>`，零描边，同心圆角）。
 */
export const MarkdownText = memo(function MarkdownText({
  text,
  textColor,
  onCopyCode,
}: MarkdownTextProps) {
  const { palette } = useAppTheme();
  const blocks = useMemo(() => parseMarkdownBlocks(text), [text]);

  if (blocks.length === 0) return null;

  return (
    <View style={styles.blockStack}>
      {blocks.map((block, idx) => {
        const key = `blk-${idx}`;
        switch (block.type) {
          case 'code':
            return (
              <CodeBlockCard
                key={key}
                lang={block.lang}
                code={block.code}
                palette={palette}
                onCopyCode={onCopyCode}
              />
            );
          case 'heading': {
            const headingStyle =
              block.level === 1
                ? styles.h1
                : block.level === 2
                  ? styles.h2
                  : block.level === 3
                    ? styles.h3
                    : styles.h4;
            return (
              <Text key={key} style={[headingStyle, { color: textColor }]}>
                {renderInlineTokens(parseInlineTokens(block.text), palette, palette.accent, key)}
              </Text>
            );
          }
          case 'quote':
            return (
              <View
                key={key}
                style={[styles.quoteBox, { backgroundColor: palette.fillSecondary }]}
              >
                <View style={[styles.quoteBar, { backgroundColor: palette.accent }]} />
                <Text style={[styles.quoteText, { color: palette.textSecondary }]}>
                  {renderInlineTokens(
                    parseInlineTokens(block.text),
                    palette,
                    palette.accent,
                    key,
                  )}
                </Text>
              </View>
            );
          case 'list':
            return (
              <View key={key} style={styles.listStack}>
                {block.items.map((item, itemIdx) => {
                  const itemKey = `${key}-li-${itemIdx}`;
                  return (
                    <View
                      key={itemKey}
                      style={[styles.listRow, item.indent > 0 && { paddingLeft: item.indent * 12 }]}
                    >
                      <Text
                        style={[
                          styles.listMarker,
                          block.ordered ? styles.listMarkerOrdered : null,
                          {
                            color: block.ordered ? palette.textSecondary : palette.accent,
                          },
                        ]}
                      >
                        {item.marker}
                      </Text>
                      <Text style={[styles.bodyText, styles.listBody, { color: textColor }]}>
                        {renderInlineTokens(
                          parseInlineTokens(item.text),
                          palette,
                          palette.accent,
                          itemKey,
                        )}
                      </Text>
                    </View>
                  );
                })}
              </View>
            );
          case 'rule':
            return (
              <View key={key} style={styles.ruleWrap}>
                <View style={[styles.rulePill, { backgroundColor: palette.fillSubtle }]} />
              </View>
            );
          case 'table': {
            const colCount = Math.max(
              block.headers.length,
              ...block.rows.map((r) => r.length),
            );
            const tableBg = palette.mode === 'dark' ? '#101013' : palette.canvasBase;
            const headerBg =
              palette.mode === 'dark' ? 'rgba(255,255,255,0.08)' : 'rgba(118,118,128,0.12)';
            const stripeBg =
              palette.mode === 'dark' ? 'rgba(255,255,255,0.03)' : 'rgba(118,118,128,0.05)';
            return (
              <View key={key} style={[styles.tableCard, { backgroundColor: tableBg }]}>
                <ScrollView
                  horizontal
                  nestedScrollEnabled
                  showsHorizontalScrollIndicator={false}
                >
                  <View>
                    <View style={[styles.tableRow, { backgroundColor: headerBg }]}>
                      {Array.from({ length: colCount }).map((_, cIdx) => {
                        const align = block.alignments[cIdx] ?? 'left';
                        return (
                          <View key={`${key}-h-${cIdx}`} style={styles.tableCell}>
                            <Text
                              style={[
                                styles.tableHeaderText,
                                { color: textColor, textAlign: align },
                              ]}
                            >
                              {renderInlineTokens(
                                parseInlineTokens(block.headers[cIdx] ?? ''),
                                palette,
                                palette.accent,
                                `${key}-h-${cIdx}`,
                              )}
                            </Text>
                          </View>
                        );
                      })}
                    </View>
                    {block.rows.map((row, rIdx) => (
                      <View
                        key={`${key}-r-${rIdx}`}
                        style={[
                          styles.tableRow,
                          rIdx % 2 === 1 ? { backgroundColor: stripeBg } : null,
                        ]}
                      >
                        {Array.from({ length: colCount }).map((__, cIdx) => {
                          const align = block.alignments[cIdx] ?? 'left';
                          return (
                            <View key={`${key}-r-${rIdx}-c-${cIdx}`} style={styles.tableCell}>
                              <Text
                                style={[
                                  styles.tableCellText,
                                  { color: textColor, textAlign: align },
                                ]}
                              >
                                {renderInlineTokens(
                                  parseInlineTokens(row[cIdx] ?? ''),
                                  palette,
                                  palette.accent,
                                  `${key}-r-${rIdx}-c-${cIdx}`,
                                )}
                              </Text>
                            </View>
                          );
                        })}
                      </View>
                    ))}
                  </View>
                </ScrollView>
              </View>
            );
          }
          case 'paragraph':
            return (
              <Text key={key} style={[styles.bodyText, { color: textColor }]}>
                {renderInlineTokens(parseInlineTokens(block.text), palette, palette.accent, key)}
              </Text>
            );
        }
      })}
    </View>
  );
});

interface PlainLinkTextProps {
  text: string;
  textColor: string;
  linkColor: string;
}

/**
 * 用户气泡专用轻量文本：保留原始纯文本语义，仅自动识别并支持点击外部链接。
 */
export const PlainLinkText = memo(function PlainLinkText({
  text,
  textColor,
  linkColor,
}: PlainLinkTextProps) {
  const { palette } = useAppTheme();
  const tokens = useMemo(() => parsePlainLinks(text), [text]);

  return (
    <Text style={[styles.bodyText, { color: textColor }]}>
      {renderInlineTokens(tokens, palette, linkColor, 'plain')}
    </Text>
  );
});

const styles = StyleSheet.create({
  blockStack: {
    gap: 7,
  },
  bodyText: {
    fontSize: 15.5,
    lineHeight: 22,
  },
  h1: {
    fontSize: 18,
    lineHeight: 24,
    fontWeight: '700',
    marginTop: 2,
  },
  h2: {
    fontSize: 17,
    lineHeight: 23,
    fontWeight: '700',
    marginTop: 2,
  },
  h3: {
    fontSize: 16,
    lineHeight: 22,
    fontWeight: '700',
    marginTop: 1,
  },
  h4: {
    fontSize: 15.5,
    lineHeight: 21,
    fontWeight: '600',
  },
  bold: {
    fontWeight: '700',
  },
  italic: {
    fontStyle: 'italic',
  },
  boldItalic: {
    fontWeight: '700',
    fontStyle: 'italic',
  },
  strike: {
    textDecorationLine: 'line-through',
  },
  link: {
    textDecorationLine: 'underline',
    fontWeight: '500',
  },
  inlineCode: {
    fontFamily: MONO_FONT,
    fontSize: 13.5,
    borderRadius: 5,
  },
  codeBlock: {
    borderRadius: CODE_BLOCK_RADIUS,
    overflow: 'hidden',
    marginVertical: 2,
    minWidth: MIN_CODE_BLOCK_WIDTH,
  },
  codeScroll: {
    width: '100%',
  },
  codeHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 10,
    paddingVertical: 6,
    gap: 8,
  },
  codeLang: {
    fontSize: 11.5,
    fontWeight: '600',
    flexShrink: 1,
  },
  copyAction: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 4,
    paddingVertical: 2,
    paddingHorizontal: 4,
  },
  copyLabel: {
    fontSize: 11.5,
    fontWeight: '600',
  },
  codeScrollContent: {
    paddingHorizontal: 10,
    paddingVertical: 9,
  },
  codeText: {
    fontFamily: MONO_FONT,
    fontSize: 13,
    lineHeight: 19,
  },
  quoteBox: {
    flexDirection: 'row',
    alignItems: 'stretch',
    gap: 8,
    paddingHorizontal: 10,
    paddingVertical: 7,
    borderRadius: CODE_BLOCK_RADIUS,
  },
  quoteBar: {
    width: 3,
    borderRadius: 2,
  },
  tableCard: {
    borderRadius: CODE_BLOCK_RADIUS,
    overflow: 'hidden',
    marginVertical: 2,
  },
  tableRow: {
    flexDirection: 'row',
  },
  tableCell: {
    minWidth: 96,
    maxWidth: 200,
    paddingHorizontal: 10,
    paddingVertical: 7,
    justifyContent: 'center',
  },
  tableHeaderText: {
    fontSize: 13,
    fontWeight: '700',
    lineHeight: 18,
  },
  tableCellText: {
    fontSize: 13,
    lineHeight: 18,
  },
  quoteText: {
    flexGrow: 1,
    flexShrink: 1,
    fontSize: 14.5,
    lineHeight: 21,
  },
  listStack: {
    gap: 4,
  },
  listRow: {
    flexDirection: 'row',
    alignItems: 'flex-start',
    gap: 6,
  },
  listMarker: {
    fontSize: 15.5,
    lineHeight: 22,
    fontWeight: '700',
    minWidth: 12,
  },
  listMarkerOrdered: {
    fontSize: 14.5,
    fontWeight: '600',
    minWidth: 18,
    ...Typography.tabular,
  },
  listBody: {
    flexGrow: 1,
    flexShrink: 1,
  },
  ruleWrap: {
    alignItems: 'center',
    paddingVertical: 4,
  },
  rulePill: {
    width: 36,
    height: 3,
    borderRadius: 2,
  },
});
