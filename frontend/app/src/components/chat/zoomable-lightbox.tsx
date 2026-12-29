import { Directory, File as ExpoFile, Paths } from 'expo-file-system';
import { Image } from 'expo-image';
import * as Sharing from 'expo-sharing';
import { useEffect, useMemo, useState } from 'react';
import { ActivityIndicator, Linking, Modal, Platform, StyleSheet, View } from 'react-native';
import { Gesture, GestureDetector, GestureHandlerRootView } from 'react-native-gesture-handler';
import Animated, {
  useAnimatedStyle,
  useSharedValue,
  withSpring,
} from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { AppIcon } from '@/components/ui/app-icon';
import { useAppTranslation } from '@/lib/i18n/provider';
import { SPRING_JELLY_PRESS } from '@/theme/motion';

export function ZoomableLightbox({
  uri,
  onClose,
  onNotify,
}: {
  uri: string | null;
  onClose: () => void;
  onNotify: (msg: string) => void;
}) {
  const { t } = useAppTranslation();
  const insets = useSafeAreaInsets();
  const [imgLoading, setImgLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const scale = useSharedValue(1);
  const savedScale = useSharedValue(1);
  const tx = useSharedValue(0);
  const ty = useSharedValue(0);
  const savedTx = useSharedValue(0);
  const savedTy = useSharedValue(0);

  const [prevUri, setPrevUri] = useState(uri);
  if (prevUri !== uri) {
    setPrevUri(uri);
    setImgLoading(Boolean(uri));
  }

  useEffect(() => {
    scale.set(1);
    savedScale.set(1);
    tx.set(0);
    ty.set(0);
    savedTx.set(0);
    savedTy.set(0);
  }, [uri, scale, savedScale, tx, ty, savedTx, savedTy]);

  const pinch = useMemo(
    () =>
      Gesture.Pinch()
        .onUpdate((e) => {
          scale.set(Math.max(1, Math.min(4, savedScale.get() * e.scale)));
        })
        .onEnd(() => {
          const cur = scale.get();
          if (cur <= 1.05) {
            scale.set(withSpring(1, SPRING_JELLY_PRESS));
            savedScale.set(1);
            tx.set(withSpring(0, SPRING_JELLY_PRESS));
            ty.set(withSpring(0, SPRING_JELLY_PRESS));
            savedTx.set(0);
            savedTy.set(0);
          } else {
            savedScale.set(cur);
          }
        }),
    [scale, savedScale, tx, ty, savedTx, savedTy],
  );

  const pan = useMemo(
    () =>
      Gesture.Pan()
        .onUpdate((e) => {
          if (savedScale.get() <= 1.05) return;
          tx.set(savedTx.get() + e.translationX);
          ty.set(savedTy.get() + e.translationY);
        })
        .onEnd(() => {
          if (savedScale.get() <= 1.05) return;
          savedTx.set(tx.get());
          savedTy.set(ty.get());
        }),
    [savedScale, savedTx, savedTy, tx, ty],
  );

  const doubleTap = useMemo(
    () =>
      Gesture.Tap()
        .numberOfTaps(2)
        .onEnd(() => {
          if (savedScale.get() > 1.1) {
            scale.set(withSpring(1, SPRING_JELLY_PRESS));
            savedScale.set(1);
            tx.set(withSpring(0, SPRING_JELLY_PRESS));
            ty.set(withSpring(0, SPRING_JELLY_PRESS));
            savedTx.set(0);
            savedTy.set(0);
          } else {
            scale.set(withSpring(2.2, SPRING_JELLY_PRESS));
            savedScale.set(2.2);
          }
        }),
    [scale, savedScale, tx, ty, savedTx, savedTy],
  );

  const gesture = useMemo(
    () => Gesture.Simultaneous(pinch, pan, doubleTap),
    [pinch, pan, doubleTap],
  );

  const imgAnimStyle = useAnimatedStyle(() => ({
    transform: [{ translateX: tx.value }, { translateY: ty.value }, { scale: scale.value }],
  }));

  const handleSaveOrShare = async () => {
    if (!uri || saving) return;
    setSaving(true);
    try {
      if (Platform.OS === 'web') {
        await Linking.openURL(uri);
        return;
      }
      let shareUri = uri;
      if (!uri.startsWith('file://')) {
        const dir = new Directory(Paths.cache, 'yuki-lightbox');
        if (!dir.exists) dir.create({ intermediates: true, idempotent: true });
        const target = new ExpoFile(dir, `yuki-image-${Date.now()}.jpg`);
        if (target.exists) target.delete();
        const downloaded = await ExpoFile.downloadFileAsync(uri, target, { idempotent: true });
        shareUri = downloaded.uri;
      }
      if (await Sharing.isAvailableAsync()) {
        await Sharing.shareAsync(shareUri);
      } else {
        onNotify(t('chat.imageSaved'));
      }
    } catch {
      onNotify(t('chat.saveImageFailed'));
    } finally {
      setSaving(false);
    }
  };

  return (
    <Modal
      visible={uri !== null}
      transparent
      animationType="fade"
      statusBarTranslucent
      onRequestClose={onClose}
    >
      <GestureHandlerRootView style={styles.lightboxBackdrop}>
        <View style={[styles.lightboxHeader, { paddingTop: insets.top + 10 }]}>
          <JellyPressable compact accessibilityLabel={t('common.close')} onPress={onClose}>
            <View style={styles.lightboxBtn}>
              <AppIcon name="close" size={20} color="#FFFFFF" />
            </View>
          </JellyPressable>
          <JellyPressable
            compact
            accessibilityLabel={t('chat.saveImage')}
            onPress={() => void handleSaveOrShare()}
            disabled={saving}
          >
            <View style={styles.lightboxBtn}>
              {saving ? (
                <ActivityIndicator size="small" color="#FFFFFF" />
              ) : (
                <AppIcon name="share" size={19} color="#FFFFFF" />
              )}
            </View>
          </JellyPressable>
        </View>

        <GestureDetector gesture={gesture}>
          <Animated.View style={[styles.lightboxStage, imgAnimStyle]}>
            {uri ? (
              <Image
                source={{ uri }}
                style={styles.lightboxImage}
                contentFit="contain"
                onLoadEnd={() => setImgLoading(false)}
                onError={() => setImgLoading(false)}
              />
            ) : null}
          </Animated.View>
        </GestureDetector>

        {imgLoading ? (
          <View style={styles.lightboxSpinner} pointerEvents="none">
            <ActivityIndicator size="large" color="#FFFFFF" />
          </View>
        ) : null}
      </GestureHandlerRootView>
    </Modal>
  );
}

const styles = StyleSheet.create({
  lightboxBackdrop: {
    flex: 1,
    backgroundColor: 'rgba(0,0,0,0.94)',
    alignItems: 'center',
    justifyContent: 'center',
  },
  lightboxHeader: {
    position: 'absolute',
    top: 0,
    left: 16,
    right: 16,
    zIndex: 10,
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  lightboxBtn: {
    width: 40,
    height: 40,
    borderRadius: 20,
    backgroundColor: 'rgba(255,255,255,0.16)',
    alignItems: 'center',
    justifyContent: 'center',
  },
  lightboxStage: {
    width: '100%',
    height: '82%',
    alignItems: 'center',
    justifyContent: 'center',
  },
  lightboxImage: {
    width: '100%',
    height: '100%',
  },
  lightboxSpinner: {
    position: 'absolute',
  },
});
