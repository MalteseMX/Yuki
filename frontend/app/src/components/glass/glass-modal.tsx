import { useEffect, useId, useMemo, type ReactNode } from 'react';
import { BackHandler, Modal, Pressable, StyleSheet, View } from 'react-native';
import Animated, {
  FadeIn,
  FadeOut,
  useAnimatedStyle,
  useReducedMotion,
  ZoomIn,
} from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { useModalPortal } from '@/components/glass/modal-portal';
import { AppText as Text } from '@/components/ui/app-text';
import { useIme } from '@/components/ui/ime-provider';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

export const MODAL_PADDING = 16;
export const MODAL_INNER_RADIUS = concentric(Radii.modal, MODAL_PADDING);

interface GlassModalProps {
  visible: boolean;
  onClose: () => void;
  position?: 'center' | 'bottom';
  dismissible?: boolean;
  children: ReactNode;
}

interface GlassModalOverlayProps {
  onClose: () => void;
  position: 'center' | 'bottom';
  dismissible: boolean;
  children: ReactNode;
}

function GlassModalOverlay({ onClose, position, dismissible, children }: GlassModalOverlayProps) {
  const insets = useSafeAreaInsets();
  const { height: keyboardHeight } = useIme();
  const reducedMotion = useReducedMotion();
  const restBottom = position === 'bottom' ? Math.max(insets.bottom, 16) + 8 : 0;

  useEffect(() => {
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      if (dismissible) {
        onClose();
      }
      return true;
    });
    return () => sub.remove();
  }, [dismissible, onClose]);

  const imeStyle = useAnimatedStyle(() => {
    const kb = keyboardHeight.get();
    if (kb <= 0) {
      return { paddingBottom: restBottom };
    }
    if (position === 'bottom') {
      return { paddingBottom: Math.max(kb + 12, restBottom) };
    }
    return { paddingBottom: kb };
  });

  return (
    <Animated.View
      style={[
        styles.backdrop,
        { paddingTop: insets.top + 12 },
        position === 'center' ? styles.alignCenter : styles.alignBottom,
        imeStyle,
      ]}
    >
      <Animated.View
        entering={FadeIn.duration(160)}
        exiting={FadeOut.duration(140)}
        style={styles.dimLayer}
      >
        <Pressable style={StyleSheet.absoluteFill} onPress={dismissible ? onClose : undefined} />
      </Animated.View>

      <Animated.View
        entering={
          reducedMotion
            ? FadeIn.duration(160)
            : ZoomIn.springify().damping(16).stiffness(280).mass(0.85)
        }
        style={position === 'center' ? styles.centerCardWrap : styles.bottomSheetWrap}
      >
        <LiquidGlassSurface
          variant="sheet"
          radius={Radii.modal}
          floating
          contentStyle={styles.sheetContent}
        >
          {children}
        </LiquidGlassSurface>
      </Animated.View>
    </Animated.View>
  );
}

export function GlassModal({
  visible,
  onClose,
  position = 'bottom',
  dismissible = true,
  children,
}: GlassModalProps) {
  const portal = useModalPortal();
  const modalId = useId();

  const overlayNode = useMemo(
    () =>
      visible ? (
        <GlassModalOverlay onClose={onClose} position={position} dismissible={dismissible}>
          {children}
        </GlassModalOverlay>
      ) : null,
    [visible, onClose, position, dismissible, children],
  );

  useEffect(() => {
    if (!portal) return;
    if (visible && overlayNode) {
      portal.mount(modalId, overlayNode);
    } else {
      portal.unmount(modalId);
    }
  }, [portal, modalId, visible, overlayNode]);

  useEffect(() => {
    if (!portal) return;
    return () => {
      portal.unmount(modalId);
    };
  }, [portal, modalId]);

  if (portal) {
    return null;
  }

  return (
    <Modal
      visible={visible}
      transparent
      animationType="none"
      statusBarTranslucent
      navigationBarTranslucent
      onRequestClose={dismissible ? onClose : undefined}
    >
      {overlayNode}
    </Modal>
  );
}

interface GlassConfirmModalProps {
  visible: boolean;
  title: string;
  message: string;
  confirmText?: string;
  cancelText?: string;
  danger?: boolean;
  loading?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}

export function GlassConfirmModal({
  visible,
  title,
  message,
  confirmText,
  cancelText,
  danger = true,
  loading = false,
  onConfirm,
  onCancel,
}: GlassConfirmModalProps) {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();

  return (
    <GlassModal visible={visible} onClose={onCancel} dismissible={!loading} position="center">
      <Text style={[styles.confirmTitle, { color: palette.text }]}>{title}</Text>
      <Text style={[styles.confirmDesc, { color: palette.textSecondary }]}>{message}</Text>

      <View style={styles.confirmActions}>
        <JellyPressable onPress={onCancel} disabled={loading} style={styles.actionFlex}>
          <View style={[styles.actionBtn, { backgroundColor: palette.fillSubtle }]}>
            <Text style={[styles.actionBtnText, { color: palette.text }]}>
              {cancelText ?? t('common.cancel')}
            </Text>
          </View>
        </JellyPressable>

        <JellyPressable
          onPress={onConfirm}
          disabled={loading}
          haptic="medium"
          style={styles.actionFlex}
        >
          <View
            style={[
              styles.actionBtn,
              { backgroundColor: danger ? palette.danger : palette.accent },
            ]}
          >
            <Text style={[styles.actionBtnText, { color: '#FFFFFF' }]}>
              {loading ? t('error.processing') : (confirmText ?? t('common.confirm'))}
            </Text>
          </View>
        </JellyPressable>
      </View>
    </GlassModal>
  );
}

const styles = StyleSheet.create({
  backdrop: {
    position: 'absolute',
    top: 0,
    right: 0,
    bottom: 0,
    left: 0,
    paddingHorizontal: 16,
  },
  alignCenter: {
    justifyContent: 'center',
    alignItems: 'center',
  },
  alignBottom: {
    justifyContent: 'flex-end',
  },
  dimLayer: {
    position: 'absolute',
    top: 0,
    right: 0,
    bottom: 0,
    left: 0,
    backgroundColor: 'rgba(8, 12, 22, 0.36)',
  },
  centerCardWrap: {
    width: '100%',
    maxWidth: 340,
  },
  bottomSheetWrap: {
    width: '100%',
    maxWidth: 520,
    alignSelf: 'center',
  },
  sheetContent: {
    padding: MODAL_PADDING,
  },
  confirmTitle: {
    fontSize: 18,
    fontWeight: '700',
    marginBottom: 8,
    textAlign: 'center',
  },
  confirmDesc: {
    fontSize: 14,
    lineHeight: 21,
    textAlign: 'center',
    marginBottom: 20,
  },
  confirmActions: {
    flexDirection: 'row',
    gap: 10,
  },
  actionFlex: {
    flex: 1,
  },
  actionBtn: {
    height: 46,
    borderRadius: MODAL_INNER_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  actionBtnText: {
    fontSize: 15,
    fontWeight: '600',
  },
});
