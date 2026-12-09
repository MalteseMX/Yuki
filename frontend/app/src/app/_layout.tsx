import { Stack, useRouter, useSegments } from 'expo-router';
import * as SplashScreen from 'expo-splash-screen';
import { useCallback, useEffect, useRef } from 'react';
import { AppState, StyleSheet } from 'react-native';
import { GestureHandlerRootView } from 'react-native-gesture-handler';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { ModalPortalProvider } from '@/components/glass/modal-portal';
import { ToastHost } from '@/components/glass/toast-host';
import { AppErrorBoundary } from '@/components/ui/error-boundary';
import { ImeProvider } from '@/components/ui/ime-provider';
import { AppLanguageProvider } from '@/lib/i18n/provider';
import {
  clearInitialNotificationResponse,
  configureNotificationHandler,
  getActiveNotificationChatId,
  getInitialNotificationTarget,
  refreshPushTokenSilently,
  subscribeNotificationResponses,
  type NotificationChatTarget,
} from '@/lib/notifications';
import { AuthProvider, useAuth } from '@/stores/auth-store';
import { ChatProvider } from '@/stores/chat-store';
import { AppThemeProvider, useAppTheme } from '@/theme/theme-provider';

SplashScreen.preventAutoHideAsync().catch(() => undefined);
configureNotificationHandler();

function RootNavigator() {
  const { ready, user } = useAuth();
  const { palette } = useAppTheme();
  const segments = useSegments();
  const router = useRouter();
  const pendingTargetRef = useRef<NotificationChatTarget | null>(null);
  const handledResponsesRef = useRef<Set<string>>(new Set());

  const flushPendingNotification = useCallback(() => {
    if (!ready) return;
    if (!user) {
      pendingTargetRef.current = null;
      return;
    }
    if (segments[0] === '(auth)') return;

    const pending = pendingTargetRef.current;
    if (!pending) return;

    pendingTargetRef.current = null;
    if (handledResponsesRef.current.has(pending.responseKey)) return;
    handledResponsesRef.current.add(pending.responseKey);
    clearInitialNotificationResponse();

    if (getActiveNotificationChatId() !== pending.assistantId) {
      router.push({ pathname: '/chat/[id]', params: { id: pending.assistantId } });
    }
  }, [ready, user, segments, router]);

  const flushRef = useRef(flushPendingNotification);
  useEffect(() => {
    flushRef.current = flushPendingNotification;
  }, [flushPendingNotification]);

  const enqueueNotificationTarget = useCallback((target: NotificationChatTarget | null) => {
    if (!target) return;
    if (handledResponsesRef.current.has(target.responseKey)) return;
    pendingTargetRef.current = target;
    flushRef.current();
  }, []);

  useEffect(() => {
    if (ready) {
      SplashScreen.hideAsync().catch(() => undefined);
    }
  }, [ready]);

  useEffect(() => {
    // 1. 处理冷启动点击推送拉起 App
    enqueueNotificationTarget(getInitialNotificationTarget());
    // 2. 处理运行期（前台/后台）点击推送
    return subscribeNotificationResponses(enqueueNotificationTarget);
  }, [enqueueNotificationTarget]);

  useEffect(() => {
    if (!ready) return;
    const routeSegments: readonly string[] = segments;
    const inAuthGroup = routeSegments[0] === '(auth)';
    const authSubRoute = routeSegments[1];
    const inOnboarding = inAuthGroup && authSubRoute === 'onboarding';
    if (!user && !inAuthGroup) {
      router.replace('/(auth)/login');
    } else if (user && inAuthGroup && !inOnboarding) {
      if (authSubRoute === 'register' && !user.settings?.onboarding_completed) {
        router.replace('/(auth)/onboarding');
      } else {
        router.replace('/(tabs)');
      }
    }
  }, [ready, user, segments, router]);

  useEffect(() => {
    flushPendingNotification();
  }, [flushPendingNotification]);

  useEffect(() => {
    if (!ready || !user?.id) return;
    void refreshPushTokenSilently();

    const sub = AppState.addEventListener('change', (state) => {
      if (state === 'active') {
        void refreshPushTokenSilently();
      }
    });
    return () => {
      sub.remove();
    };
  }, [ready, user?.id]);

  return (
    <Stack
      screenOptions={{
        headerShown: false,
        contentStyle: { backgroundColor: palette.canvasBase },
        animation: 'ios_from_right',
      }}
    >
      <Stack.Screen name="(auth)" options={{ animation: 'fade' }} />
      <Stack.Screen name="(tabs)" options={{ animation: 'fade' }} />
      <Stack.Screen name="chat/[id]" />
      <Stack.Screen name="assistant/new" options={{ presentation: 'modal' }} />
      <Stack.Screen name="assistant/[id]/index" />
      <Stack.Screen name="assistant/[id]/desktop" options={{ animation: 'fade' }} />
      <Stack.Screen name="assistant/[id]/edit" />
      <Stack.Screen name="assistant/[id]/schedules" />
      <Stack.Screen name="assistant/[id]/webhooks" />
      <Stack.Screen name="assistant/[id]/memory" />
      <Stack.Screen name="schedule/editor" options={{ presentation: 'modal' }} />
      <Stack.Screen name="mcp/index" />
      <Stack.Screen name="security/index" />
      <Stack.Screen name="credits/index" />
    </Stack>
  );
}

export default function RootLayout() {
  return (
    <AppErrorBoundary>
      <GestureHandlerRootView style={styles.root}>
        <SafeAreaProvider>
          <AppLanguageProvider>
            <ImeProvider>
              <AppThemeProvider>
                <AuthProvider>
                  <ChatProvider>
                    <ModalPortalProvider overlay={<ToastHost />}>
                      <RootNavigator />
                    </ModalPortalProvider>
                  </ChatProvider>
                </AuthProvider>
              </AppThemeProvider>
            </ImeProvider>
          </AppLanguageProvider>
        </SafeAreaProvider>
      </GestureHandlerRootView>
    </AppErrorBoundary>
  );
}

const styles = StyleSheet.create({
  root: {
    flex: 1,
  },
});
