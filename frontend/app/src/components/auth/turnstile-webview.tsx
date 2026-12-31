import { useMemo } from 'react';
import { StyleSheet, View } from 'react-native';
import { WebView, type WebViewMessageEvent } from 'react-native-webview';
import { DEFAULT_API_BASE_URL } from '@/lib/api/client';

interface TurnstileWebViewProps {
  siteKey: string;
  action?: string;
  theme: 'light' | 'dark';
  resetKey: number;
  onToken: (token: string) => void;
  onExpire?: () => void;
  onError?: (message: string) => void;
}

/**
 * Embedded OS system WebView (WKWebView on iOS, android.webkit.WebView on Android)
 * hosting the Yuki Turnstile challenge page under `yuki.maltese.app` with zero bundled browser engine.
 */
export function TurnstileWebView({
  siteKey,
  action = 'register',
  theme,
  resetKey,
  onToken,
  onExpire,
  onError,
}: TurnstileWebViewProps) {
  const uri = useMemo(
    () =>
      `${DEFAULT_API_BASE_URL}/auth/challenge?embed=1&siteKey=${encodeURIComponent(
        siteKey,
      )}&action=${encodeURIComponent(action)}&theme=${encodeURIComponent(theme)}&r=${resetKey}`,
    [siteKey, action, theme, resetKey],
  );

  if (!siteKey) {
    return null;
  }

  const handleMessage = (event: WebViewMessageEvent) => {
    try {
      const data = JSON.parse(event.nativeEvent.data) as {
        type?: string;
        event?: string;
        token?: string;
        error?: string;
      };
      if (!data || data.type !== 'yuki-turnstile') {
        return;
      }
      if (data.event === 'token' && data.token) {
        onToken(data.token);
      } else if (data.event === 'expired') {
        onToken('');
        onExpire?.();
      } else if (data.event === 'error') {
        onToken('');
        onError?.(data.error || '人机验证失败，请重试');
      }
    } catch {
      // ignore unrelated bridge payloads
    }
  };

  return (
    <View style={styles.container}>
      <WebView
        key={resetKey}
        source={{ uri }}
        style={styles.webview}
        originWhitelist={['https://*']}
        javaScriptEnabled
        domStorageEnabled
        scrollEnabled={false}
        bounces={false}
        showsVerticalScrollIndicator={false}
        showsHorizontalScrollIndicator={false}
        onMessage={handleMessage}
        onError={() => onError?.('无法加载人机验证组件，请检查网络')}
      />
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    height: 76,
    width: '100%',
    overflow: 'hidden',
    borderRadius: 12,
  },
  webview: {
    flex: 1,
    backgroundColor: 'transparent',
  },
});
