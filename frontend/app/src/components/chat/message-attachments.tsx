import { File as ExpoFile } from 'expo-file-system';
import { Image } from 'expo-image';
import * as Sharing from 'expo-sharing';
import * as WebBrowser from 'expo-web-browser';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { ActivityIndicator, Linking, Platform, StyleSheet, View } from 'react-native';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { hapticReject } from '@/lib/haptics';
import { useAppTranslation } from '@/lib/i18n/provider';
import { computeBubbleImageFrame } from '@/lib/media/image-layout';
import {
  downloadAndCacheMedia,
  getCachedMediaFile,
  getCachedMediaUri,
} from '@/lib/storage/media-cache';
import {
  fetchSignedMediaUrl,
  getCachedMediaUrl,
  getDiskBackedMediaUrl,
  invalidateMediaUrl,
  type CachedMediaUrl,
} from '@/lib/storage/media-url-cache';
import type { MessagePart } from '@/lib/types/api';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii } from '@/theme/tokens';

const MEDIA_INSET = 4;
const MEDIA_INNER_RADIUS = concentric(Radii.bubble, MEDIA_INSET);
const FILE_CHIP_RADIUS = concentric(Radii.bubble, 10);

export function RemoteImageBubble({
  assetId,
  width,
  height,
  onPreview,
}: {
  assetId: string;
  width?: number;
  height?: number;
  onPreview: (url: string) => void;
}) {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();
  const frameSize = useMemo(() => computeBubbleImageFrame(width, height), [width, height]);
  const [imageState, setImageState] = useState<{
    assetId: string;
    urls: CachedMediaUrl | null;
    loadFailed: boolean;
  }>(() => ({
    assetId,
    urls: getDiskBackedMediaUrl(assetId),
    loadFailed: false,
  }));
  const [reloading, setReloading] = useState(false);
  const retriedAssetRef = useRef<string | null>(null);
  const mountedRef = useRef(true);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  const currentUrls =
    imageState.assetId === assetId ? imageState.urls : getDiskBackedMediaUrl(assetId);
  const loadFailed = imageState.assetId === assetId ? imageState.loadFailed : false;

  useEffect(() => {
    if (currentUrls || loadFailed) return;
    let active = true;
    fetchSignedMediaUrl(assetId)
      .then((entry) => {
        if (active) {
          setImageState({ assetId, urls: entry, loadFailed: false });
        }
        const remoteThumb = entry.thumb ?? entry.url;
        if (remoteThumb) {
          void downloadAndCacheMedia(assetId, 'thumb', remoteThumb).then((cachedFile) => {
            if (active && cachedFile) {
              setImageState((prev) =>
                prev.assetId === assetId
                  ? {
                      assetId,
                      urls: {
                        url: prev.urls?.url ?? entry.url,
                        thumb: cachedFile.uri,
                        expiresAtMs: Number.MAX_SAFE_INTEGER,
                      },
                      loadFailed: false,
                    }
                  : prev,
              );
            }
          });
        }
      })
      .catch(() => {
        if (active) {
          setImageState({ assetId, urls: null, loadFailed: true });
        }
      });
    return () => {
      active = false;
    };
  }, [assetId, currentUrls, loadFailed]);

  const handleImageError = useCallback(() => {
    if (retriedAssetRef.current === assetId) {
      setImageState((prev) => ({
        assetId,
        urls: prev.assetId === assetId ? prev.urls : null,
        loadFailed: true,
      }));
      return;
    }
    retriedAssetRef.current = assetId;
    invalidateMediaUrl(assetId);
    setReloading(true);
    fetchSignedMediaUrl(assetId, true)
      .then((entry) => {
        if (!mountedRef.current) return;
        setImageState({ assetId, urls: entry, loadFailed: false });
        if (entry.thumb ?? entry.url) {
          void downloadAndCacheMedia(assetId, 'thumb', entry.thumb ?? entry.url);
        }
      })
      .catch(() => {
        if (mountedRef.current) {
          setImageState({ assetId, urls: null, loadFailed: true });
        }
      })
      .finally(() => {
        if (mountedRef.current) setReloading(false);
      });
  }, [assetId]);

  const handleManualRetry = useCallback(() => {
    if (reloading) return;
    retriedAssetRef.current = null;
    setReloading(true);
    invalidateMediaUrl(assetId);
    fetchSignedMediaUrl(assetId, true)
      .then((entry) => {
        if (!mountedRef.current) return;
        setImageState({ assetId, urls: entry, loadFailed: false });
        if (entry.thumb ?? entry.url) {
          void downloadAndCacheMedia(assetId, 'thumb', entry.thumb ?? entry.url);
        }
      })
      .catch(() => {
        if (mountedRef.current) {
          setImageState({ assetId, urls: null, loadFailed: true });
        }
      })
      .finally(() => {
        if (mountedRef.current) setReloading(false);
      });
  }, [assetId, reloading]);

  const handleOpenPreview = useCallback(async () => {
    const localFull = getCachedMediaUri(assetId, 'full');
    if (localFull) {
      onPreview(localFull);
      return;
    }
    const cached = getCachedMediaUrl(assetId);
    if (cached && cached.url.startsWith('http')) {
      onPreview(cached.url);
      void downloadAndCacheMedia(assetId, 'full', cached.url);
      return;
    }
    try {
      const fresh = await fetchSignedMediaUrl(assetId, true);
      if (mountedRef.current) {
        setImageState({ assetId, urls: fresh, loadFailed: false });
      }
      onPreview(fresh.url);
      void downloadAndCacheMedia(assetId, 'full', fresh.url);
    } catch {
      const localThumb = getCachedMediaUri(assetId, 'thumb');
      if (localThumb) {
        onPreview(localThumb);
      } else if (currentUrls?.url) {
        onPreview(currentUrls.url);
      }
    }
  }, [assetId, onPreview, currentUrls]);

  if (loadFailed) {
    return (
      <JellyPressable onPress={handleManualRetry}>
        <View style={[styles.imagePlaceholder, frameSize, { backgroundColor: palette.fillSubtle }]}>
          {reloading ? (
            <ActivityIndicator size="small" color={palette.accent} />
          ) : (
            <>
              <AppIcon name="refresh" size={22} color={palette.textSecondary} />
              <Text style={[styles.imageRetryText, { color: palette.textSecondary }]}>
                {t('chat.imageRetry')}
              </Text>
            </>
          )}
        </View>
      </JellyPressable>
    );
  }

  if (!currentUrls) {
    return (
      <View style={[styles.imagePlaceholder, frameSize, { backgroundColor: palette.fillSubtle }]}>
        <AppIcon name="image" size={24} color={palette.textTertiary} />
      </View>
    );
  }

  return (
    <JellyPressable onPress={() => void handleOpenPreview()}>
      <Image
        source={{ uri: currentUrls.thumb ?? currentUrls.url }}
        style={[styles.bubbleImage, frameSize]}
        contentFit="cover"
        onError={handleImageError}
      />
    </JellyPressable>
  );
}

export function FileAttachmentChip({
  part,
  isMine,
  onNotify,
}: {
  part: MessagePart;
  isMine: boolean;
  onNotify?: (msg: string) => void;
}) {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();
  const [opening, setOpening] = useState(false);

  const handleOpen = async () => {
    if (opening) return;
    if (!part.assetId) {
      hapticReject();
      onNotify?.(t('chat.attachmentUnavailable'));
      return;
    }

    setOpening(true);
    try {
      const assetId = part.assetId;
      const filename = part.filename || t('chat.attachmentFile');
      const mimeType = part.mimeType?.trim() || undefined;

      if (Platform.OS === 'web') {
        const entry = await fetchSignedMediaUrl(assetId);
        await WebBrowser.openBrowserAsync(entry.url).catch(() => Linking.openURL(entry.url));
        return;
      }

      let downloaded: ExpoFile | null = getCachedMediaFile(assetId, 'file', filename);
      if (!downloaded) {
        try {
          const entry = await fetchSignedMediaUrl(assetId);
          downloaded = await downloadAndCacheMedia(assetId, 'file', entry.url, filename);
        } catch {
          downloaded = null;
        }
        if (!downloaded) {
          invalidateMediaUrl(assetId);
          const fresh = await fetchSignedMediaUrl(assetId, true);
          downloaded = await downloadAndCacheMedia(assetId, 'file', fresh.url, filename);
        }
      }
      if (!downloaded) {
        throw new Error('attachment download failed');
      }

      const canPreview = await downloaded
        .canPreview(mimeType ? { mimeType } : undefined)
        .catch(() => false);
      if (canPreview) {
        try {
          await downloaded.preview({ title: filename, mimeType });
          return;
        } catch {
          // Fall back to system share sheet when native preview cannot open the file.
        }
      }

      const canShare = await Sharing.isAvailableAsync().catch(() => false);
      if (canShare) {
        await Sharing.shareAsync(
          downloaded.uri,
          Platform.OS === 'android'
            ? { mimeType, dialogTitle: filename }
            : { dialogTitle: filename },
        );
        return;
      }

      hapticReject();
      onNotify?.(t('chat.fileUnsupported'));
    } catch {
      hapticReject();
      onNotify?.(t('chat.downloadFailed'));
    } finally {
      setOpening(false);
    }
  };

  return (
    <JellyPressable disabled={opening} onPress={() => void handleOpen()}>
      <View
        style={[
          styles.fileChip,
          {
            backgroundColor: isMine ? 'rgba(255,255,255,0.18)' : palette.fillSecondary,
          },
        ]}
      >
        {opening ? (
          <ActivityIndicator size="small" color={isMine ? '#FFFFFF' : palette.accent} />
        ) : (
          <AppIcon name="document" size={18} color={isMine ? '#FFFFFF' : palette.accent} />
        )}
        <View style={styles.fileMeta}>
          <Text
            numberOfLines={1}
            style={[styles.fileName, { color: isMine ? '#FFFFFF' : palette.text }]}
          >
            {part.filename || t('chat.attachmentFile')}
          </Text>
          {opening ? (
            <Text
              style={[
                styles.fileSub,
                { color: isMine ? 'rgba(255,255,255,0.78)' : palette.textSecondary },
              ]}
            >
              {t('chat.preparingFile')}
            </Text>
          ) : null}
        </View>
      </View>
    </JellyPressable>
  );
}

const styles = StyleSheet.create({
  bubbleImage: {
    width: 220,
    height: 170,
    borderRadius: MEDIA_INNER_RADIUS,
  },
  imagePlaceholder: {
    width: 220,
    height: 170,
    borderRadius: MEDIA_INNER_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 8,
    paddingHorizontal: 14,
  },
  imageRetryText: {
    fontSize: 12,
    fontWeight: '500',
    textAlign: 'center',
  },
  fileChip: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingHorizontal: 10,
    paddingVertical: 8,
    borderRadius: FILE_CHIP_RADIUS,
  },
  fileMeta: {
    flexShrink: 1,
    gap: 1,
  },
  fileName: {
    fontSize: 13,
    fontWeight: '600',
    maxWidth: 180,
  },
  fileSub: {
    fontSize: 11,
    fontWeight: '500',
  },
});
