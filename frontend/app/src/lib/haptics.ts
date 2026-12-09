import * as Haptics from 'expo-haptics';
import { Platform } from 'react-native';

const ANDROID_SDK =
  Platform.OS === 'android'
    ? typeof Platform.Version === 'number'
      ? Platform.Version
      : Number(Platform.Version) || 0
    : 0;

function fireAndroid(primary: Haptics.AndroidHaptics, fallback?: Haptics.AndroidHaptics): void {
  Haptics.performAndroidHapticsAsync(primary).catch(() => {
    if (fallback && fallback !== primary) {
      Haptics.performAndroidHapticsAsync(fallback).catch(() => undefined);
    }
  });
}

/**
 * 轻触反馈：Android 走硬件线性马达 `HapticFeedbackConstants.CONTEXT_CLICK`（零 Vibrator 嗡嗡振动），
 * iOS 走 Taptic Engine Light Impact。
 */
export function hapticTap(): void {
  if (Platform.OS === 'web') return;
  if (Platform.OS === 'android') {
    fireAndroid(Haptics.AndroidHaptics.Context_Click);
    return;
  }
  Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light).catch(() => undefined);
}

/**
 * 主动作确认（发送消息、保存表单、确认弹窗）：Android 走 `CONFIRM` 线性马达波形。
 */
export function hapticConfirm(): void {
  if (Platform.OS === 'web') return;
  if (Platform.OS === 'android') {
    fireAndroid(
      ANDROID_SDK >= 30 ? Haptics.AndroidHaptics.Confirm : Haptics.AndroidHaptics.Context_Click,
      Haptics.AndroidHaptics.Context_Click,
    );
    return;
  }
  Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium).catch(() => undefined);
}

/**
 * 长按唤起操作菜单：Android 走 `LONG_PRESS` 线性马达波形。
 */
export function hapticLongPress(): void {
  if (Platform.OS === 'web') return;
  if (Platform.OS === 'android') {
    fireAndroid(Haptics.AndroidHaptics.Long_Press);
    return;
  }
  Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium).catch(() => undefined);
}

/**
 * 开关/置顶切换：Android 14+ 走 `TOGGLE_ON` / `TOGGLE_OFF`，低版本回退 `CLOCK_TICK`。
 */
export function hapticToggle(enabled: boolean): void {
  if (Platform.OS === 'web') return;
  if (Platform.OS === 'android') {
    const preferred =
      ANDROID_SDK >= 34
        ? enabled
          ? Haptics.AndroidHaptics.Toggle_On
          : Haptics.AndroidHaptics.Toggle_Off
        : Haptics.AndroidHaptics.Clock_Tick;
    fireAndroid(preferred, Haptics.AndroidHaptics.Clock_Tick);
    return;
  }
  Haptics.selectionAsync().catch(() => undefined);
}

/**
 * 分段控件、底部岛屿切栏、日历日期点选：Android 14+ 走 `SEGMENT_TICK`，低版本回退 `CLOCK_TICK`。
 */
export function hapticSegment(): void {
  if (Platform.OS === 'web') return;
  if (Platform.OS === 'android') {
    const preferred =
      ANDROID_SDK >= 34 ? Haptics.AndroidHaptics.Segment_Tick : Haptics.AndroidHaptics.Clock_Tick;
    fireAndroid(preferred, Haptics.AndroidHaptics.Clock_Tick);
    return;
  }
  Haptics.selectionAsync().catch(() => undefined);
}

/**
 * 滚轮高频刻度（时间滚轮高速滚动）：Android 14+ 走极轻 `SEGMENT_FREQUENT_TICK`，低版本回退 `CLOCK_TICK`。
 */
export function hapticWheelTick(): void {
  if (Platform.OS === 'web') return;
  if (Platform.OS === 'android') {
    const preferred =
      ANDROID_SDK >= 34
        ? Haptics.AndroidHaptics.Segment_Frequent_Tick
        : Haptics.AndroidHaptics.Clock_Tick;
    fireAndroid(preferred, Haptics.AndroidHaptics.Clock_Tick);
    return;
  }
  Haptics.selectionAsync().catch(() => undefined);
}

/**
 * 任务完成/复制成功：Android 走 `CONFIRM`，iOS 走 Notification Success。
 */
export function hapticSuccess(): void {
  if (Platform.OS === 'web') return;
  if (Platform.OS === 'android') {
    fireAndroid(
      ANDROID_SDK >= 30 ? Haptics.AndroidHaptics.Confirm : Haptics.AndroidHaptics.Context_Click,
      Haptics.AndroidHaptics.Context_Click,
    );
    return;
  }
  Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => undefined);
}

/**
 * 错误/拒绝提示：Android 走 `REJECT`，iOS 走 Notification Error。
 */
export function hapticReject(): void {
  if (Platform.OS === 'web') return;
  if (Platform.OS === 'android') {
    fireAndroid(
      ANDROID_SDK >= 30 ? Haptics.AndroidHaptics.Reject : Haptics.AndroidHaptics.Long_Press,
      Haptics.AndroidHaptics.Long_Press,
    );
    return;
  }
  Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error).catch(() => undefined);
}
