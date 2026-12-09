import AsyncStorage from '@react-native-async-storage/async-storage';
import Constants from 'expo-constants';
import {
  addNotificationResponseReceivedListener,
  AndroidImportance,
  clearLastNotificationResponse,
  getExpoPushTokenAsync,
  getLastNotificationResponse,
  getPermissionsAsync,
  IosAuthorizationStatus,
  requestPermissionsAsync,
  setNotificationChannelAsync,
  setNotificationHandler,
  type NotificationPermissionsStatus,
  type NotificationResponse,
} from 'expo-notifications';
import { Platform } from 'react-native';
import { yukiApi } from '@/lib/api/yuki';
import { translate as t } from '@/lib/i18n';

export const PUSH_PREF_KEY = 'yuki_app_push_enabled';

export interface NotificationChatTarget {
  responseKey: string;
  assistantId: string;
}

let activeChatId: string | null = null;
let handlerConfigured = false;
let lastUploadedToken: string | null = null;

/**
 * 同步当前用户正在查看的助手对话 ID，供前台推送展示策略判断是否静默不打扰。
 */
export function setActiveNotificationChatId(assistantId: string | null): void {
  activeChatId = assistantId;
}

export function getActiveNotificationChatId(): string | null {
  return activeChatId;
}

export function resetPushTokenSyncState(): void {
  lastUploadedToken = null;
}

/**
 * 解析推送载荷中的 `assistant_id`（与后端 `send_message.go` 下发字段 100% 对齐）。
 */
export function extractAssistantIdFromData(data: unknown): string | null {
  if (!data || typeof data !== 'object') return null;
  const record = data as Record<string, unknown>;

  if (typeof record.assistant_id === 'string') {
    const trimmed = record.assistant_id.trim();
    if (trimmed) return trimmed;
  }

  // 兼容部分 Android 通道将 data 封装在 dataString JSON 中的情况
  if (typeof record.dataString === 'string') {
    try {
      const parsed = JSON.parse(record.dataString) as Record<string, unknown>;
      if (typeof parsed?.assistant_id === 'string') {
        const trimmed = parsed.assistant_id.trim();
        if (trimmed) return trimmed;
      }
    } catch {
      // ignore malformed JSON
    }
  }

  return null;
}

function extractTargetFromResponse(
  response: NotificationResponse | null | undefined,
): NotificationChatTarget | null {
  if (!response?.notification?.request) return null;
  const assistantId = extractAssistantIdFromData(response.notification.request.content?.data);
  if (!assistantId) return null;
  const identifier = response.notification.request.identifier || 'unknown';
  const date = response.notification.date ?? 0;
  return {
    responseKey: `${identifier}:${date}:${assistantId}`,
    assistantId,
  };
}

/**
 * 注册全局前台通知处理器：
 * 若用户当前不在目标助手会话页，则展示横幅/通知列表并播放提醒音；
 * 若正在该会话页内聊天，则静默忽略，避免重复打扰。
 */
export function configureNotificationHandler(): void {
  if (Platform.OS === 'web' || handlerConfigured) return;
  handlerConfigured = true;

  setNotificationHandler({
    handleNotification: async (notification) => {
      const targetAssistantId = extractAssistantIdFromData(notification.request.content?.data);
      const isViewingTarget = Boolean(targetAssistantId) && targetAssistantId === activeChatId;

      if (isViewingTarget) {
        return {
          shouldShowBanner: false,
          shouldShowList: false,
          shouldPlaySound: false,
          shouldSetBadge: false,
        };
      }

      return {
        shouldShowBanner: true,
        shouldShowList: true,
        shouldPlaySound: true,
        shouldSetBadge: false,
      };
    },
  });
}

export async function ensureAndroidNotificationChannel(): Promise<void> {
  if (Platform.OS !== 'android') return;
  await setNotificationChannelAsync('default', {
    name: t('profile.notifications'),
    importance: AndroidImportance.HIGH,
    vibrationPattern: [0, 150],
  });
}

function getExpoProjectId(): string | undefined {
  return Constants.expoConfig?.extra?.eas?.projectId ?? Constants.easConfig?.projectId;
}

function isNotificationPermissionGranted(status: NotificationPermissionsStatus): boolean {
  return (
    status.granted ||
    status.status === 'granted' ||
    status.ios?.status === IosAuthorizationStatus.PROVISIONAL
  );
}

export async function getPushEnabledPreference(): Promise<boolean> {
  try {
    const val = await AsyncStorage.getItem(PUSH_PREF_KEY);
    return val === 'true';
  } catch {
    return false;
  }
}

export async function enablePushNotifications(): Promise<{
  granted: boolean;
  token: string | null;
}> {
  if (Platform.OS === 'web') {
    return { granted: false, token: null };
  }

  await ensureAndroidNotificationChannel();
  const perms = await requestPermissionsAsync();
  if (!isNotificationPermissionGranted(perms)) {
    return { granted: false, token: null };
  }

  const projectId = getExpoProjectId();
  const tokenRes = await getExpoPushTokenAsync(projectId ? { projectId } : undefined).catch(
    () => null,
  );
  const token = tokenRes?.data ?? null;

  if (token) {
    await yukiApi.upsertPushToken(token);
    lastUploadedToken = token;
  }

  await AsyncStorage.setItem(PUSH_PREF_KEY, 'true');
  return { granted: true, token };
}

export async function disablePushNotifications(): Promise<void> {
  lastUploadedToken = null;
  await yukiApi.upsertPushToken('').catch(() => undefined);
  await AsyncStorage.setItem(PUSH_PREF_KEY, 'false');
}

/**
 * 已开启通知的用户在登录/启动或切回前台时静默校验系统权限并刷新上报 Push Token（绝不弹窗请求权限）。
 */
export async function refreshPushTokenSilently(): Promise<void> {
  if (Platform.OS === 'web') return;
  try {
    const enabled = await getPushEnabledPreference();
    if (!enabled) return;

    const perms = await getPermissionsAsync();
    if (!isNotificationPermissionGranted(perms)) return;

    await ensureAndroidNotificationChannel();

    const projectId = getExpoProjectId();
    const tokenRes = await getExpoPushTokenAsync(projectId ? { projectId } : undefined).catch(
      () => null,
    );
    const token = tokenRes?.data?.trim();
    if (!token || token === lastUploadedToken) return;

    await yukiApi.upsertPushToken(token);
    lastUploadedToken = token;
  } catch {
    // 静默刷新失败不打扰用户正常使用
  }
}

export function getInitialNotificationTarget(): NotificationChatTarget | null {
  if (Platform.OS === 'web') return null;
  try {
    const response = getLastNotificationResponse();
    return extractTargetFromResponse(response);
  } catch {
    return null;
  }
}

export function clearInitialNotificationResponse(): void {
  if (Platform.OS === 'web') return;
  try {
    clearLastNotificationResponse();
  } catch {
    // ignore unavailability
  }
}

export function subscribeNotificationResponses(
  onTarget: (target: NotificationChatTarget) => void,
): () => void {
  if (Platform.OS === 'web') {
    return () => undefined;
  }

  const sub = addNotificationResponseReceivedListener((response) => {
    const target = extractTargetFromResponse(response);
    if (target) {
      onTarget(target);
    }
  });

  return () => {
    sub.remove();
  };
}
