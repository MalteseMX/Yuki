import { Image } from 'expo-image';
import { LinearGradient } from 'expo-linear-gradient';
import { useEffect, useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { AppText as Text } from '@/components/ui/app-text';
import { yukiApi } from '@/lib/api/yuki';
import { downloadAndCacheMedia, getCachedMediaUri } from '@/lib/storage/media-cache';
import { useAppTheme } from '@/theme/theme-provider';
import { pickAvatarGradient } from '@/theme/tokens';

const avatarUrlCache = new Map<string, { url: string; expiresAt: number }>();

export function clearAvatarUrlCache(): void {
  avatarUrlCache.clear();
}

interface AvatarBadgeProps {
  name: string;
  seed?: string;
  imageUrl?: string | null;
  assetId?: string | null;
  size?: number;
  online?: boolean;
  dotColor?: string;
}

export function AvatarBadge({
  name,
  seed,
  imageUrl,
  assetId,
  size = 48,
  online = false,
  dotColor = '#30D158',
}: AvatarBadgeProps) {
  const { palette } = useAppTheme();
  const diskCachedUrl = assetId ? getCachedMediaUri(assetId, 'thumb') : null;
  const cachedUrl = diskCachedUrl || (assetId ? (avatarUrlCache.get(assetId)?.url ?? null) : null);
  const [fetched, setFetched] = useState<{ assetId: string; url: string } | null>(null);

  useEffect(() => {
    if (imageUrl || !assetId || diskCachedUrl) return;
    const hit = avatarUrlCache.get(assetId);
    if (hit && hit.expiresAt > Date.now()) return;
    let active = true;
    yukiApi
      .getMediaUrl(assetId)
      .then((res) => {
        const uri = res.thumbnail_url || res.url;
        if (!uri) return;
        avatarUrlCache.set(assetId, { url: uri, expiresAt: Date.now() + 8 * 60 * 1000 });
        if (active) setFetched({ assetId, url: uri });
        void downloadAndCacheMedia(assetId, 'thumb', uri).then((cachedFile) => {
          if (active && cachedFile) {
            setFetched({ assetId, url: cachedFile.uri });
          }
        });
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, [assetId, imageUrl, diskCachedUrl]);

  const effectiveUrl =
    imageUrl || (assetId && fetched?.assetId === assetId ? fetched.url : null) || cachedUrl;
  const initial = (name.trim().charAt(0) || 'D').toUpperCase();
  const gradient = pickAvatarGradient(seed || name || 'yuki');

  return (
    <View style={{ width: size, height: size }}>
      {effectiveUrl ? (
        <Image
          source={{ uri: effectiveUrl }}
          style={{ width: size, height: size, borderRadius: size / 2 }}
          contentFit="cover"
        />
      ) : (
        <LinearGradient
          colors={[gradient[0], gradient[1]]}
          start={{ x: 0, y: 0 }}
          end={{ x: 1, y: 1 }}
          style={[
            styles.circle,
            {
              width: size,
              height: size,
              borderRadius: size / 2,
            },
          ]}
        >
          <Text style={[styles.letter, { fontSize: Math.round(size * 0.42) }]}>{initial}</Text>
        </LinearGradient>
      )}
      {online ? (
        <View
          style={[
            styles.statusDot,
            {
              backgroundColor: dotColor,
              borderColor: palette.cardSurface,
              width: Math.max(11, Math.round(size * 0.24)),
              height: Math.max(11, Math.round(size * 0.24)),
              borderRadius: Math.max(6, Math.round(size * 0.12)),
            },
          ]}
        />
      ) : null}
    </View>
  );
}

const styles = StyleSheet.create({
  circle: {
    alignItems: 'center',
    justifyContent: 'center',
  },
  letter: {
    color: '#FFFFFF',
    fontWeight: '700',
  },
  statusDot: {
    position: 'absolute',
    right: 0,
    bottom: 0,
    borderWidth: 2,
  },
});
