import * as DocumentPicker from 'expo-document-picker';
import { Image } from 'expo-image';
import * as ImagePicker from 'expo-image-picker';
import { useEffect, useRef, useState } from 'react';
import {
  ActivityIndicator,
  Keyboard,
  Platform,
  ScrollView,
  StyleSheet,
  useWindowDimensions,
  View,
} from 'react-native';
import Animated, { FadeIn, FadeInDown, FadeOut, FadeOutDown, useReducedMotion } from 'react-native-reanimated';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { AppIcon } from '@/components/ui/app-icon';
import {
  AppText as Text,
  AppTextInput,
  type AppTextInputHandle,
} from '@/components/ui/app-text';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import { formatMessagePreview } from '@/lib/formatters/chat';
import { hapticReject, hapticToggle } from '@/lib/haptics';
import { prepareImageForUpload } from '@/lib/media/image-compress';
import { cacheLocalFileForAsset } from '@/lib/storage/media-cache';
import type { Message, MessagePart } from '@/lib/types/api';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii, YUKI_LAYOUT } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

// 同心圆角几何推导（无边框悬浮岛）：
// 1. 底部输入岛：按钮直径 36 (R=18)，均匀内边距 6 -> R_outer = 18 + 6 = 24
const COMPOSER_PAD = 6;
const CIRCLE_BTN_SIZE = 36;
const COMPOSER_OUTER_RADIUS = CIRCLE_BTN_SIZE / 2 + COMPOSER_PAD;
// 2. 快捷功能盘：R_outer = 24，内边距 12 -> 子图标 R = concentric(24, 12) = 12
const TRAY_OUTER_RADIUS = 24;
const TRAY_PAD = 12;
const TRAY_ICON_RADIUS = concentric(TRAY_OUTER_RADIUS, TRAY_PAD);
// 3. 待发附件胶囊：R_outer = 15，内边距 5 -> 缩略图 R = concentric(15, 5) = 10
const ATTACH_OUTER_RADIUS = 15;
const ATTACH_PAD = 5;
const ATTACH_THUMB_RADIUS = concentric(ATTACH_OUTER_RADIUS, ATTACH_PAD);

export interface PendingAttachment {
  assetId: string;
  type: 'image' | 'file';
  filename: string;
  mimeType: string;
  localUri?: string;
  width?: number;
  height?: number;
}

interface GlassComposerProps {
  bottomInset: number;
  initialText?: string;
  initialAttachments?: PendingAttachment[];
  replyTarget?: Message | null;
  replySenderName?: string;
  isRunning?: boolean;
  onCancelRun?: () => void;
  onCancelReply?: () => void;
  onDraftChange?: (text: string, attachments: PendingAttachment[]) => void;
  onSend: (text: string, parts: MessagePart[], replyToSeq?: number) => Promise<void>;
  onOpenSchedules: () => void;
  onError?: (msg: string) => void;
}

export function GlassComposer({
  bottomInset,
  initialText = '',
  initialAttachments = [],
  replyTarget,
  replySenderName,
  isRunning = false,
  onCancelRun,
  onCancelReply,
  onDraftChange,
  onSend,
  onOpenSchedules,
  onError,
}: GlassComposerProps) {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();
  const reducedMotion = useReducedMotion();
  const [text, setText] = useState(initialText);
  const [attachments, setAttachments] = useState<PendingAttachment[]>(initialAttachments);
  const [menuOpen, setMenuOpen] = useState(false);
  const [originalQuality, setOriginalQuality] = useState(false);
  const [activeUploads, setActiveUploads] = useState(0);
  const [uploadProgress, setUploadProgress] = useState(0);
  const uploadControllersRef = useRef<Set<AbortController>>(new Set());
  const uploading = activeUploads > 0;
  const [sending, setSending] = useState(false);
  const inputRef = useRef<AppTextInputHandle>(null);
  const latestTextRef = useRef(text);
  const latestAttachmentsRef = useRef(attachments);

  useEffect(() => {
    latestTextRef.current = text;
  }, [text]);

  useEffect(() => {
    latestAttachmentsRef.current = attachments;
  }, [attachments]);

  useEffect(() => {
    if (replyTarget) {
      inputRef.current?.focus();
    }
  }, [replyTarget]);

  useEffect(() => {
    const controllers = uploadControllersRef.current;
    return () => {
      for (const ctrl of controllers) {
        ctrl.abort();
      }
      controllers.clear();
    };
  }, []);

  const canSend = (text.trim().length > 0 || attachments.length > 0) && !uploading && !sending;

  const cancelUploads = () => {
    for (const ctrl of uploadControllersRef.current) {
      ctrl.abort();
    }
    uploadControllersRef.current.clear();
  };

  const uploadFile = async (
    uri: string,
    name: string,
    mimeType: string,
    kind: 'image' | 'file',
    webFile?: File,
    dimensions?: { width?: number; height?: number },
  ) => {
    const controller = new AbortController();
    uploadControllersRef.current.add(controller);
    setActiveUploads((count) => count + 1);
    setUploadProgress(0.05);
    try {
      const asset = await yukiApi.uploadMedia(
        { uri, name, mimeType, webFile },
        {
          signal: controller.signal,
          onProgress: (frac) => setUploadProgress(frac),
        },
      );
      if (kind === 'image') {
        cacheLocalFileForAsset(asset.id, 'full', uri, asset.filename || name);
      }
      const added: PendingAttachment = {
        assetId: asset.id,
        type: kind,
        filename: asset.filename || name,
        mimeType: asset.mimeType || mimeType,
        localUri: kind === 'image' ? uri : undefined,
        width: dimensions?.width,
        height: dimensions?.height,
      };
      const nextAtts = [...latestAttachmentsRef.current, added];
      latestAttachmentsRef.current = nextAtts;
      setAttachments(nextAtts);
      onDraftChange?.(latestTextRef.current, nextAtts);
    } catch (err) {
      if (err instanceof ApiError && err.code === 'upload_cancelled') {
        onError?.(t('chat.uploadCancelled'));
      } else {
        hapticReject();
        onError?.(err instanceof ApiError ? err.message : t('chat.attachmentFailed'));
      }
    } finally {
      uploadControllersRef.current.delete(controller);
      setActiveUploads((count) => {
        const next = Math.max(0, count - 1);
        if (next === 0) setUploadProgress(0);
        return next;
      });
    }
  };

  const handlePickImage = async (fromCamera: boolean) => {
    const useOriginal = originalQuality;
    setMenuOpen(false);
    try {
      if (fromCamera) {
        const perm = await ImagePicker.requestCameraPermissionsAsync();
        if (!perm.granted) {
          onError?.(t('chat.cameraPermission'));
          return;
        }
        const res = await ImagePicker.launchCameraAsync({ quality: useOriginal ? 1 : 0.9 });
        if (res.canceled || !res.assets?.[0]) return;
        const asset = res.assets[0];
        const prepared = await prepareImageForUpload({
          uri: asset.uri,
          filename: asset.fileName || `photo-${Date.now()}.jpg`,
          mimeType: asset.mimeType || 'image/jpeg',
          width: asset.width,
          height: asset.height,
          webFile: asset.file,
          originalQuality: useOriginal,
        });
        await uploadFile(
          prepared.uri,
          prepared.filename,
          prepared.mimeType,
          'image',
          prepared.webFile,
          { width: prepared.width, height: prepared.height },
        );
      } else {
        const res = await ImagePicker.launchImageLibraryAsync({
          mediaTypes: ['images'],
          quality: useOriginal ? 1 : 0.9,
          allowsMultipleSelection: true,
          selectionLimit: 6,
          preferredAssetRepresentationMode: ImagePicker.UIImagePickerPreferredAssetRepresentationMode.Current,
        });
        if (res.canceled || !res.assets?.length) return;
        for (const asset of res.assets) {
          const prepared = await prepareImageForUpload({
            uri: asset.uri,
            filename: asset.fileName || `image-${Date.now()}.jpg`,
            mimeType: asset.mimeType || 'image/jpeg',
            width: asset.width,
            height: asset.height,
            webFile: asset.file,
            originalQuality: useOriginal,
          });
          await uploadFile(
            prepared.uri,
            prepared.filename,
            prepared.mimeType,
            'image',
            prepared.webFile,
            { width: prepared.width, height: prepared.height },
          );
        }
      }
    } catch {
      onError?.(t('chat.imagePickFailed'));
    }
  };

  const handlePickDocument = async () => {
    setMenuOpen(false);
    try {
      const res = await DocumentPicker.getDocumentAsync({ copyToCacheDirectory: true, base64: false });
      if (res.canceled || !res.assets?.[0]) return;
      const doc = res.assets[0];
      try {
        await uploadFile(
          doc.uri,
          doc.name || `file-${Date.now()}`,
          doc.mimeType || 'application/octet-stream',
          'file',
          doc.file,
        );
      } finally {
        if (Platform.OS === 'web' && doc.uri.startsWith('blob:')) {
          URL.revokeObjectURL(doc.uri);
        }
      }
    } catch {
      onError?.(t('chat.filePickFailed'));
    }
  };

  const handleSubmit = async () => {
    if (!canSend) return;
    const content = text.trim();
    const parts: MessagePart[] = [];
    if (content) {
      parts.push({ type: 'text', text: content });
    }
    for (const att of attachments) {
      parts.push({
        type: att.type,
        assetId: att.assetId,
        filename: att.filename,
        mimeType: att.mimeType,
        ...(att.width && att.height ? { width: att.width, height: att.height } : {}),
      });
    }

    const replySeq = replyTarget && replyTarget.seq > 0 ? Math.floor(replyTarget.seq) : undefined;
    latestTextRef.current = '';
    latestAttachmentsRef.current = [];
    setText('');
    setAttachments([]);
    setMenuOpen(false);
    onDraftChange?.('', []);
    onCancelReply?.();
    setSending(true);
    try {
      await onSend(content, parts, replySeq);
    } finally {
      setSending(false);
    }
  };

  const { width: windowWidth } = useWindowDimensions();
  const isRegular = windowWidth >= YUKI_LAYOUT.splitBreakpointPx;

  return (
    <View
      style={[
        styles.wrapper,
        isRegular ? styles.wrapperRegular : null,
        { paddingBottom: Math.max(bottomInset, 10) + 6 },
      ]}
    >
      {menuOpen ? (
        <Animated.View
          entering={
            reducedMotion
              ? FadeIn.duration(140)
              : FadeInDown.springify().damping(26).stiffness(360)
          }
          exiting={reducedMotion ? FadeOut.duration(120) : FadeOutDown.duration(140)}
          style={styles.trayWrap}
        >
          <LiquidGlassSurface
            variant="island"
            radius={TRAY_OUTER_RADIUS}
            floating
            contentStyle={styles.trayPanel}
          >
            <View style={styles.trayGrid}>
              <JellyPressable onPress={() => void handlePickImage(false)} style={styles.trayItem}>
                <View style={[styles.trayIcon, { backgroundColor: palette.accentSoft }]}>
                  <AppIcon name="image" size={20} color={palette.accent} />
                </View>
                <Text style={[styles.trayLabel, { color: palette.text }]}>{t('chat.photoLibrary')}</Text>
              </JellyPressable>

              <JellyPressable onPress={() => void handlePickImage(true)} style={styles.trayItem}>
                <View style={[styles.trayIcon, { backgroundColor: palette.successSoft }]}>
                  <AppIcon name="camera" size={20} color={palette.success} />
                </View>
                <Text style={[styles.trayLabel, { color: palette.text }]}>{t('chat.takePhoto')}</Text>
              </JellyPressable>

              <JellyPressable onPress={() => void handlePickDocument()} style={styles.trayItem}>
                <View style={[styles.trayIcon, { backgroundColor: palette.purpleSoft }]}>
                  <AppIcon name="document" size={20} color={palette.purple} />
                </View>
                <Text style={[styles.trayLabel, { color: palette.text }]}>{t('chat.file')}</Text>
              </JellyPressable>

              <JellyPressable
                onPress={() => {
                  setMenuOpen(false);
                  onOpenSchedules();
                }}
                style={styles.trayItem}
              >
                <View style={[styles.trayIcon, { backgroundColor: palette.warningSoft }]}>
                  <AppIcon name="clock" size={20} color={palette.warning} />
                </View>
                <Text style={[styles.trayLabel, { color: palette.text }]}>{t('chat.remind')}</Text>
              </JellyPressable>
            </View>

            <View style={styles.qualityRow}>
              <JellyPressable
                compact
                haptic="none"
                onPress={() => {
                  const next = !originalQuality;
                  hapticToggle(next);
                  setOriginalQuality(next);
                }}
              >
                <View
                  style={[
                    styles.qualityPill,
                    {
                      backgroundColor: originalQuality ? palette.accentSoft : palette.fillSubtle,
                    },
                  ]}
                >
                  <View
                    style={[
                      styles.qualityRadio,
                      {
                        borderColor: originalQuality ? palette.accentFill : palette.textTertiary,
                        backgroundColor: originalQuality ? palette.accentFill : 'transparent',
                      },
                    ]}
                  >
                    {originalQuality ? <AppIcon name="check" size={10} color="#FFFFFF" /> : null}
                  </View>
                  <Text
                    style={[
                      styles.qualityText,
                      { color: originalQuality ? palette.accent : palette.textSecondary },
                    ]}
                  >
                    {originalQuality ? t('chat.originalImage') : t('chat.standardQuality')}
                  </Text>
                </View>
              </JellyPressable>
            </View>
          </LiquidGlassSurface>
        </Animated.View>
      ) : null}

      {replyTarget ? (
        <Animated.View
          entering={
            reducedMotion
              ? FadeIn.duration(130)
              : FadeInDown.springify().damping(26).stiffness(360)
          }
          exiting={reducedMotion ? FadeOut.duration(110) : FadeOutDown.duration(130)}
        >
          <LiquidGlassSurface
            variant="island"
            radius={Radii.island}
            floating
            contentStyle={styles.replyBanner}
          >
            <View style={[styles.replyAccentBar, { backgroundColor: palette.accent }]} />
            <View style={styles.replyMeta}>
              <Text numberOfLines={1} style={[styles.replyLabel, { color: palette.accent }]}>
                {t('chat.replyTo', {
                  name: replyTarget.role === 'user' ? t('chat.me') : replySenderName || t('chat.assistant'),
                })}
              </Text>
              <Text
                numberOfLines={1}
                style={[styles.replyPreview, { color: palette.textSecondary }]}
              >
                {formatMessagePreview(replyTarget, t)}
              </Text>
            </View>
            <JellyPressable compact accessibilityLabel={t('common.cancel')} onPress={onCancelReply}>
              <AppIcon name="close" size={16} color={palette.textSecondary} />
            </JellyPressable>
          </LiquidGlassSurface>
        </Animated.View>
      ) : null}

      {uploading ? (
        <LiquidGlassSurface
          variant="chip"
          radius={Radii.island}
          floating
          contentStyle={styles.uploadBanner}
        >
          <ActivityIndicator size="small" color={palette.accent} />
          <View style={styles.uploadMeta}>
            <Text style={[styles.uploadLabel, { color: palette.text }]}>
              {t('chat.uploading', { percent: Math.round(uploadProgress * 100) })}
            </Text>
            <View style={[styles.uploadTrack, { backgroundColor: palette.fillSubtle }]}>
              <View
                style={[
                  styles.uploadFill,
                  {
                    backgroundColor: palette.accent,
                    width: `${Math.max(6, Math.round(uploadProgress * 100))}%`,
                  },
                ]}
              />
            </View>
          </View>
          <JellyPressable compact accessibilityLabel={t('common.cancel')} onPress={cancelUploads}>
            <AppIcon name="close" size={16} color={palette.textSecondary} />
          </JellyPressable>
        </LiquidGlassSurface>
      ) : null}

      {attachments.length > 0 ? (
        <ScrollView
          horizontal
          showsHorizontalScrollIndicator={false}
          contentContainerStyle={styles.attachBar}
        >
          {attachments.map((att) => (
            <LiquidGlassSurface
              key={att.assetId}
              variant="chip"
              radius={ATTACH_OUTER_RADIUS}
              floating
              contentStyle={styles.attachChip}
            >
              {att.localUri ? (
                <Image source={{ uri: att.localUri }} style={styles.attachThumb} contentFit="cover" />
              ) : (
                <AppIcon name="document" size={16} color={palette.accent} />
              )}
              <Text numberOfLines={1} style={[styles.attachName, { color: palette.text }]}>
                {att.filename}
              </Text>
              <JellyPressable
                compact
                accessibilityLabel={t('common.delete')}
                onPress={() => {
                  const nextAtts = latestAttachmentsRef.current.filter(
                    (item) => item.assetId !== att.assetId,
                  );
                  latestAttachmentsRef.current = nextAtts;
                  setAttachments(nextAtts);
                  onDraftChange?.(latestTextRef.current, nextAtts);
                }}
              >
                <AppIcon name="close" size={15} color={palette.textSecondary} />
              </JellyPressable>
            </LiquidGlassSurface>
          ))}
        </ScrollView>
      ) : null}

      <LiquidGlassSurface
        variant="island"
        radius={COMPOSER_OUTER_RADIUS}
        floating
        interactive
        contentStyle={styles.composerRow}
      >
        <JellyPressable
          compact
          accessibilityLabel={t('chat.attach')}
          accessibilityState={{ expanded: menuOpen }}
          onPress={() => {
            setMenuOpen((prev) => {
              const next = !prev;
              if (next) Keyboard.dismiss();
              return next;
            });
          }}
        >
          <View
            key={menuOpen ? 'open' : 'closed'}
            style={[
              styles.iconCircle,
              {
                backgroundColor: menuOpen ? palette.accentSoft : palette.fillSubtle,
              },
            ]}
          >
            {uploading ? (
              <ActivityIndicator size="small" color={palette.accent} />
            ) : (
              <AppIcon
                name={menuOpen ? 'close' : 'plus'}
                size={20}
                color={menuOpen ? palette.accent : palette.textSecondary}
              />
            )}
          </View>
        </JellyPressable>

        <AppTextInput
          ref={inputRef}
          accessibilityLabel={t('chat.placeholder')}
          placeholder={t('chat.placeholder')}
          placeholderTextColor={palette.textTertiary}
          multiline
          textAlignVertical="center"
          value={text}
          onChangeText={(nextText) => {
            latestTextRef.current = nextText;
            setText(nextText);
            onDraftChange?.(nextText, latestAttachmentsRef.current);
          }}
          onFocus={() => setMenuOpen(false)}
          style={[styles.input, { color: palette.text }]}
        />

        {isRunning && !canSend && onCancelRun ? (
          <JellyPressable
            compact
            accessibilityLabel={t('chat.stop')}
            onPress={onCancelRun}
            haptic="medium"
          >
            <View style={[styles.sendCircle, { backgroundColor: palette.dangerFill }]}>
              <AppIcon name="stop" size={16} color="#FFFFFF" />
            </View>
          </JellyPressable>
        ) : (
          <JellyPressable
            compact
            accessibilityLabel={t('chat.send')}
            disabled={!canSend}
            onPress={() => void handleSubmit()}
            haptic="medium"
          >
            <View
              key={canSend ? 'active' : 'idle'}
              style={[
                styles.sendCircle,
                { backgroundColor: canSend ? palette.accentFill : palette.fillSubtle },
              ]}
            >
              <AppIcon
                name="send"
                size={18}
                color={canSend ? '#FFFFFF' : palette.textTertiary}
              />
            </View>
          </JellyPressable>
        )}
      </LiquidGlassSurface>
    </View>
  );
}

const styles = StyleSheet.create({
  wrapper: {
    paddingHorizontal: 14,
    gap: 8,
  },
  wrapperRegular: {
    width: '100%',
    maxWidth: YUKI_LAYOUT.detailMaxWidthPx,
    alignSelf: 'center',
  },
  trayWrap: {
    width: '100%',
  },
  trayPanel: {
    padding: TRAY_PAD,
    gap: 10,
  },
  trayGrid: {
    flexDirection: 'row',
    justifyContent: 'space-around',
  },
  qualityRow: {
    flexDirection: 'row',
    justifyContent: 'center',
  },
  qualityPill: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    height: 28,
    paddingHorizontal: 11,
    borderRadius: Radii.pill,
  },
  qualityRadio: {
    width: 15,
    height: 15,
    borderRadius: 8,
    borderWidth: 1.5,
    alignItems: 'center',
    justifyContent: 'center',
  },
  qualityText: {
    fontSize: 12,
    fontWeight: '600',
  },
  trayItem: {
    alignItems: 'center',
    gap: 6,
    minWidth: 68,
    paddingHorizontal: 4,
  },
  trayIcon: {
    width: 44,
    height: 44,
    borderRadius: TRAY_ICON_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  trayLabel: {
    fontSize: 11.5,
    fontWeight: '600',
  },
  attachBar: {
    gap: 8,
    paddingHorizontal: 2,
  },
  replyBanner: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    paddingHorizontal: 12,
    paddingVertical: 9,
  },
  replyAccentBar: {
    width: 3,
    height: 30,
    borderRadius: 2,
  },
  replyMeta: {
    flex: 1,
    gap: 2,
  },
  replyLabel: {
    fontSize: 12,
    fontWeight: '700',
  },
  replyPreview: {
    fontSize: 13,
  },
  attachChip: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    padding: ATTACH_PAD,
    paddingRight: 10,
  },
  attachThumb: {
    width: 24,
    height: 24,
    borderRadius: ATTACH_THUMB_RADIUS,
  },
  attachName: {
    fontSize: 12,
    maxWidth: 110,
  },
  uploadBanner: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    paddingHorizontal: 12,
    paddingVertical: 8,
  },
  uploadMeta: {
    flex: 1,
    gap: 5,
  },
  uploadLabel: {
    fontSize: 12.5,
    fontWeight: '600',
  },
  uploadTrack: {
    height: 4,
    borderRadius: 2,
    overflow: 'hidden',
  },
  uploadFill: {
    height: '100%',
    borderRadius: 2,
  },
  composerRow: {
    flexDirection: 'row',
    alignItems: 'flex-end',
    padding: COMPOSER_PAD,
    gap: 8,
  },
  iconCircle: {
    width: CIRCLE_BTN_SIZE,
    height: CIRCLE_BTN_SIZE,
    borderRadius: CIRCLE_BTN_SIZE / 2,
    alignItems: 'center',
    justifyContent: 'center',
    overflow: 'hidden',
  },
  input: {
    flex: 1,
    fontSize: 15.5,
    minHeight: CIRCLE_BTN_SIZE,
    maxHeight: 120,
    paddingHorizontal: 0,
    ...(Platform.OS === 'android'
      ? {
          paddingTop: 4,
          paddingBottom: 4,
        }
      : {
          lineHeight: 21,
          paddingTop: 7.5,
          paddingBottom: 7.5,
        }),
  },
  sendCircle: {
    width: CIRCLE_BTN_SIZE,
    height: CIRCLE_BTN_SIZE,
    borderRadius: CIRCLE_BTN_SIZE / 2,
    alignItems: 'center',
    justifyContent: 'center',
    overflow: 'hidden',
  },
});
