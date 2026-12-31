import { useRouter } from 'expo-router';
import { useEffect, useRef, useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { TurnstileWebView } from '@/components/auth/turnstile-webview';
import { BentoCard } from '@/components/glass/bento-card';
import { GlassStage } from '@/components/glass/glass-stage';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { showAppToast } from '@/components/glass/toast-host';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text, type AppTextInputHandle } from '@/components/ui/app-text';
import { GroupedInputRow } from '@/components/ui/glass-input';
import { ImeAwareView } from '@/components/ui/ime-provider';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import { useAppTranslation } from '@/lib/i18n/provider';
import type { PublicAuthConfig } from '@/lib/types/api';
import { useAppTheme } from '@/theme/theme-provider';
import { Radii } from '@/theme/tokens';

export default function ForgotPasswordScreen() {
  const { t } = useAppTranslation();
  const { palette, mode } = useAppTheme();
  const router = useRouter();
  const insets = useSafeAreaInsets();

  const [authConfig, setAuthConfig] = useState<PublicAuthConfig>({
    registrationEnabled: true,
    turnstileEnabled: false,
    turnstileSiteKey: '',
    emailVerificationRequired: false,
    passwordResetEnabled: true,
  });
  const [email, setEmail] = useState('');
  const [code, setCode] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [turnstileToken, setTurnstileToken] = useState('');
  const [turnstileResetKey, setTurnstileResetKey] = useState(0);
  const [sendingCode, setSendingCode] = useState(false);
  const [cooldown, setCooldown] = useState(0);
  const [codeHint, setCodeHint] = useState('');
  const [errorMsg, setErrorMsg] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const codeRef = useRef<AppTextInputHandle>(null);
  const passwordRef = useRef<AppTextInputHandle>(null);

  useEffect(() => {
    let active = true;
    void yukiApi
      .getAuthConfig()
      .then((cfg) => {
        if (active) setAuthConfig(cfg);
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    if (cooldown <= 0) return;
    const timer = setInterval(() => {
      setCooldown((prev) => (prev > 1 ? prev - 1 : 0));
    }, 1000);
    return () => clearInterval(timer);
  }, [cooldown]);

  const handleSendCode = async () => {
    const cleanEmail = email.trim();
    if (!cleanEmail || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(cleanEmail)) {
      setErrorMsg(t('error.email'));
      return;
    }
    if (authConfig.turnstileEnabled && !turnstileToken) {
      setErrorMsg('请先完成人机安全验证，再获取重置验证码');
      return;
    }
    setErrorMsg('');
    setCodeHint('');
    setSendingCode(true);
    try {
      const res = await yukiApi.requestPasswordReset({
        email: cleanEmail,
        turnstileToken: authConfig.turnstileEnabled ? turnstileToken : undefined,
      });
      setCooldown(res.cooldownSeconds || 60);
      setCodeHint('若该邮箱已注册，验证码已发送（10 分钟内有效）');
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : '验证码发送失败，请稍后重试');
    } finally {
      setSendingCode(false);
      if (authConfig.turnstileEnabled) {
        setTurnstileToken('');
        setTurnstileResetKey((k) => k + 1);
      }
    }
  };

  const handleReset = async () => {
    const cleanEmail = email.trim();
    const cleanCode = code.trim();
    if (!cleanEmail || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(cleanEmail)) {
      setErrorMsg(t('error.email'));
      return;
    }
    if (!/^\d{6}$/.test(cleanCode)) {
      setErrorMsg('请输入 6 位数字邮箱验证码');
      return;
    }
    if (newPassword.length < 8) {
      setErrorMsg(t('error.passwordLength'));
      return;
    }
    setErrorMsg('');
    setSubmitting(true);
    try {
      await yukiApi.resetPassword({
        email: cleanEmail,
        code: cleanCode,
        newPassword,
      });
      showAppToast('密码已重置，请使用新密码登录', 'success');
      router.replace('/(auth)/login');
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : '密码重置失败，请检查验证码');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <GlassStage>
      <ImeAwareView style={styles.flex}>
        <ScrollView
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={[
            styles.scrollContent,
            { paddingTop: insets.top + 36, paddingBottom: insets.bottom + 32 },
          ]}
        >
          <View style={styles.headerBlock}>
            <Text style={[styles.title, { color: palette.text }]}>重置密码</Text>
            <Text style={[styles.subtitle, { color: palette.textSecondary }]}>
              通过注册邮箱接收 6 位验证码以设置新密码
            </Text>
          </View>

          <View style={styles.formContainer}>
            <BentoCard padding={0} radius={Radii.card}>
              <GroupedInputRow
                label={t('auth.email')}
                icon="mail"
                placeholder="name@example.com"
                keyboardType="email-address"
                autoCapitalize="none"
                autoCorrect={false}
                returnKeyType="next"
                onSubmitEditing={() => codeRef.current?.focus()}
                value={email}
                onChangeText={setEmail}
              />

              <GroupedInputRow
                inputRef={codeRef}
                label="邮箱验证码"
                icon="key"
                placeholder="6 位数字验证码"
                keyboardType="number-pad"
                maxLength={6}
                returnKeyType="next"
                onSubmitEditing={() => passwordRef.current?.focus()}
                value={code}
                onChangeText={(txt) => setCode(txt.replace(/\D+/g, '').slice(0, 6))}
                rightAccessory={
                  <JellyPressable
                    compact
                    disabled={sendingCode || submitting || cooldown > 0}
                    onPress={() => void handleSendCode()}
                  >
                    <View
                      style={[
                        styles.codeBtn,
                        {
                          backgroundColor: palette.accentSoft,
                          opacity: sendingCode || cooldown > 0 ? 0.55 : 1,
                        },
                      ]}
                    >
                      <Text style={[styles.codeBtnText, { color: palette.accent }]}>
                        {sendingCode ? '发送中' : cooldown > 0 ? `${cooldown}s` : '获取验证码'}
                      </Text>
                    </View>
                  </JellyPressable>
                }
              />

              <GroupedInputRow
                inputRef={passwordRef}
                label="新密码"
                icon="lock"
                placeholder={t('auth.passwordHint')}
                secureTextEntry={!showPassword}
                returnKeyType="done"
                value={newPassword}
                onChangeText={setNewPassword}
                onSubmitEditing={() => void handleReset()}
                rightAccessory={
                  <JellyPressable compact onPress={() => setShowPassword((prev) => !prev)}>
                    <AppIcon
                      name={showPassword ? 'eye-off' : 'eye'}
                      size={18}
                      color={palette.textTertiary}
                    />
                  </JellyPressable>
                }
                isLast
              />
            </BentoCard>

            {codeHint ? (
              <Text style={[styles.hintText, { color: palette.accent }]}>{codeHint}</Text>
            ) : null}

            {authConfig.turnstileEnabled && authConfig.turnstileSiteKey ? (
              <TurnstileWebView
                siteKey={authConfig.turnstileSiteKey}
                action="password_reset"
                theme={mode === 'dark' ? 'dark' : 'light'}
                resetKey={turnstileResetKey}
                onToken={(tok) => {
                  setTurnstileToken(tok);
                  if (tok && errorMsg) setErrorMsg('');
                }}
                onExpire={() => setTurnstileToken('')}
                onError={(msg) => setErrorMsg(msg)}
              />
            ) : null}

            {errorMsg ? (
              <Text style={[styles.errorText, { color: palette.danger }]}>{errorMsg}</Text>
            ) : null}

            <JellyPressable
              onPress={() => void handleReset()}
              disabled={submitting}
              haptic="medium"
            >
              <View style={[styles.submitBtn, { backgroundColor: palette.accentFill }]}>
                <Text style={styles.submitText}>{submitting ? '重置中…' : '确认重置密码'}</Text>
              </View>
            </JellyPressable>
          </View>

          <JellyPressable
            onPress={() => router.replace('/(auth)/login')}
            style={styles.switchBtn}
          >
            <Text style={[styles.switchText, { color: palette.textSecondary }]}>
              <Text style={{ color: palette.accent, fontWeight: '600' }}>
                {t('auth.backToLogin')}
              </Text>
            </Text>
          </JellyPressable>
        </ScrollView>
      </ImeAwareView>
    </GlassStage>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  scrollContent: {
    flexGrow: 1,
    justifyContent: 'center',
    paddingHorizontal: 20,
  },
  headerBlock: {
    alignItems: 'center',
    marginBottom: 24,
    gap: 6,
  },
  title: {
    fontSize: 26,
    fontWeight: '700',
    letterSpacing: -0.4,
  },
  subtitle: {
    fontSize: 13.5,
    textAlign: 'center',
  },
  formContainer: {
    width: '100%',
    maxWidth: 420,
    alignSelf: 'center',
    gap: 16,
  },
  codeBtn: {
    paddingHorizontal: 10,
    paddingVertical: 6,
    borderRadius: 8,
  },
  codeBtnText: {
    fontSize: 12,
    fontWeight: '600',
  },
  hintText: {
    fontSize: 12.5,
    textAlign: 'center',
  },
  errorText: {
    fontSize: 13,
    textAlign: 'center',
  },
  submitBtn: {
    height: 50,
    borderRadius: Radii.control,
    alignItems: 'center',
    justifyContent: 'center',
  },
  submitText: {
    color: '#FFFFFF',
    fontSize: 16,
    fontWeight: '600',
  },
  switchBtn: {
    marginTop: 20,
    alignSelf: 'center',
    padding: 8,
  },
  switchText: {
    fontSize: 14,
  },
});
