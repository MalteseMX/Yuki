import * as Clipboard from 'expo-clipboard';
import * as WebBrowser from 'expo-web-browser';
import { memo, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Linking, Platform, ScrollView, StyleSheet, useWindowDimensions, View } from 'react-native';
import {
  parseInlineTokens,
  parseMarkdownBlocks,
  parsePlainLinks,
  type InlineToken,
} from '@yuki/core/markdown';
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
