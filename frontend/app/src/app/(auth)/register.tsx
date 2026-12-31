import { useRouter } from 'expo-router';
import { useEffect, useRef, useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { TurnstileWebView } from '@/components/auth/turnstile-webview';
import { BentoCard } from '@/components/glass/bento-card';
import { GlassStage } from '@/components/glass/glass-stage';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text, type AppTextInputHandle } from '@/components/ui/app-text';
import { GroupedInputRow } from '@/components/ui/glass-input';
import { ImeAwareView } from '@/components/ui/ime-provider';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import { useAppTranslation } from '@/lib/i18n/provider';
import type { PublicAuthConfig } from '@/lib/types/api';
import { useAuth } from '@/stores/auth-store';
import { useAppTheme } from '@/theme/theme-provider';
import { Radii } from '@/theme/tokens';

export default function RegisterScreen() {
  const { t } = useAppTranslation();
  const { palette, mode } = useAppTheme();
  const { register } = useAuth();
  const router = useRouter();
  const insets = useSafeAreaInsets();

  const [authConfig, setAuthConfig] = useState<PublicAuthConfig>({
    registrationEnabled: true,
    turnstileEnabled: false,
    turnstileSiteKey: '',
    emailVerificationRequired: false,
  });
  const [email, setEmail] = useState('');
  const [emailCode, setEmailCode] = useState('');
  const [sendingCode, setSendingCode] = useState(false);
  const [codeCooldown, setCodeCooldown] = useState(0);
  const [codeHint, setCodeHint] = useState('');
  const [username, setUsername] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [turnstileToken, setTurnstileToken] = useState('');
  const [turnstileResetKey, setTurnstileResetKey] = useState(0);
  const [errorMsg, setErrorMsg] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const codeRef = useRef<AppTextInputHandle>(null);
  const usernameRef = useRef<AppTextInputHandle>(null);
  const displayNameRef = useRef<AppTextInputHandle>(null);
  const passwordRef = useRef<AppTextInputHandle>(null);

  useEffect(() => {
    let active = true;
    void yukiApi
      .getAuthConfig()
      .then((cfg) => {
        if (active) setAuthConfig(cfg);
      })
      .catch(() => {
        // fallback to defaults
      });
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    if (codeCooldown <= 0) return;
    const timer = setInterval(() => {
      setCodeCooldown((prev) => (prev > 1 ? prev - 1 : 0));
    }, 1000);
    return () => clearInterval(timer);
  }, [codeCooldown]);

  const handleSendEmailCode = async () => {
    if (!authConfig.registrationEnabled) {
      setErrorMsg('当前已暂停公开注册');
      return;
    }
    const cleanEmail = email.trim();
    if (!cleanEmail || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(cleanEmail)) {
      setErrorMsg(t('error.email'));
      return;
    }
    if (authConfig.turnstileEnabled && !turnstileToken) {
      setErrorMsg('请先完成人机安全验证，再获取邮箱验证码');
      return;
    }
    setErrorMsg('');
    setCodeHint('');
    setSendingCode(true);
    try {
      const res = await yukiApi.sendRegisterEmailCode({
        email: cleanEmail,
        turnstileToken: authConfig.turnstileEnabled ? turnstileToken : undefined,
      });
      setCodeCooldown(res.cooldownSeconds || 60);
      setCodeHint('验证码已发送至邮箱，10 分钟内有效');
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

  const handleRegister = async () => {
    if (!authConfig.registrationEnabled) {
      setErrorMsg('当前已暂停公开注册');
      return;
    }
    const cleanEmail = email.trim();
    const cleanUsername = username.trim();
    const cleanCode = emailCode.trim();
    if (!cleanEmail || !cleanUsername || !password) {
      setErrorMsg(t('auth.registrationMissing'));
      return;
    }
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(cleanEmail)) {
      setErrorMsg(t('error.email'));
      return;
    }
    if (authConfig.emailVerificationRequired && !/^\d{6}$/.test(cleanCode)) {
      setErrorMsg('请输入 6 位数字邮箱验证码');
      return;
    }
    if (cleanUsername.length < 2 || cleanUsername.length > 64) {
      setErrorMsg(t('error.usernameLength'));
      return;
    }
    if (password.length < 8) {
      setErrorMsg(t('error.passwordLength'));
      return;
    }
    if (!authConfig.emailVerificationRequired && authConfig.turnstileEnabled && !turnstileToken) {
      setErrorMsg('请先完成人机安全验证');
      return;
    }
    setErrorMsg('');
    setSubmitting(true);
    try {
      await register({
        email: cleanEmail,
        username: cleanUsername,
        displayName: displayName.trim() || undefined,
        password,
        turnstileToken:
          !authConfig.emailVerificationRequired && authConfig.turnstileEnabled
            ? turnstileToken
            : undefined,
        emailVerificationCode: authConfig.emailVerificationRequired ? cleanCode : undefined,
      });
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('auth.registrationFailed'));
      if (!authConfig.emailVerificationRequired && authConfig.turnstileEnabled) {
        setTurnstileToken('');
        setTurnstileResetKey((k) => k + 1);
      }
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
            { paddingTop: insets.top + 32, paddingBottom: insets.bottom + 32 },
          ]}
        >
          <View style={styles.headerBlock}>
            <Text style={[styles.title, { color: palette.text }]}>{t('auth.createAccount')}</Text>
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
                onSubmitEditing={() =>
                  authConfig.emailVerificationRequired
                    ? codeRef.current?.focus()
                    : usernameRef.current?.focus()
                }
                value={email}
                onChangeText={setEmail}
              />

              {authConfig.emailVerificationRequired ? (
                <GroupedInputRow
                  inputRef={codeRef}
                  label="邮箱验证码"
                  icon="key"
                  placeholder="6 位数字验证码"
                  keyboardType="number-pad"
                  maxLength={6}
                  returnKeyType="next"
                  onSubmitEditing={() => usernameRef.current?.focus()}
                  value={emailCode}
                  onChangeText={(txt) => setEmailCode(txt.replace(/\D+/g, '').slice(0, 6))}
                  rightAccessory={
                    <JellyPressable
                      compact
                      disabled={
                        sendingCode ||
                        submitting ||
                        codeCooldown > 0 ||
                        !authConfig.registrationEnabled
                      }
                      onPress={() => void handleSendEmailCode()}
                    >
                      <View
                        style={[
                          styles.codeBtn,
                          {
                            backgroundColor: palette.accentSoft,
                            opacity: sendingCode || codeCooldown > 0 ? 0.55 : 1,
                          },
                        ]}
                      >
                        <Text style={[styles.codeBtnText, { color: palette.accent }]}>
                          {sendingCode ? '发送中' : codeCooldown > 0 ? `${codeCooldown}s` : '获取验证码'}
                        </Text>
                      </View>
                    </JellyPressable>
                  }
                />
              ) : null}

              <GroupedInputRow
                inputRef={usernameRef}
                label={t('auth.username')}
                icon="person"
                placeholder={t('auth.usernameHint')}
                autoCapitalize="none"
                autoCorrect={false}
                returnKeyType="next"
                onSubmitEditing={() => displayNameRef.current?.focus()}
                value={username}
                onChangeText={setUsername}
              />

              <GroupedInputRow
                inputRef={displayNameRef}
                label={t('auth.nickname')}
                icon="sparkles"
                placeholder={t('auth.nicknameHint')}
                returnKeyType="next"
                onSubmitEditing={() => passwordRef.current?.focus()}
                value={displayName}
                onChangeText={setDisplayName}
              />

              <GroupedInputRow
                inputRef={passwordRef}
                label={t('auth.password')}
                icon="lock"
                placeholder={t('auth.passwordHint')}
                secureTextEntry={!showPassword}
                returnKeyType="done"
                value={password}
                onChangeText={setPassword}
                onSubmitEditing={() => void handleRegister()}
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

            {!authConfig.registrationEnabled ? (
              <Text style={[styles.errorText, { color: palette.warning }]}>
                当前站点已暂停公开注册，如需账号请联系管理员。
              </Text>
            ) : null}

            {authConfig.turnstileEnabled && authConfig.turnstileSiteKey ? (
              <TurnstileWebView
                siteKey={authConfig.turnstileSiteKey}
                action="register"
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
              onPress={() => void handleRegister()}
              disabled={submitting || !authConfig.registrationEnabled}
              haptic="medium"
            >
              <View style={[styles.submitBtn, { backgroundColor: palette.accentFill }]}>
                <Text style={styles.submitText}>{submitting ? t('auth.signingUp') : t('auth.join')}</Text>
              </View>
            </JellyPressable>
          </View>

          <JellyPressable
            onPress={() => router.replace('/(auth)/login')}
            style={styles.switchBtn}
          >
            <Text style={[styles.switchText, { color: palette.textSecondary }]}>
              {t('auth.hasAccount')}{' '}
              <Text style={{ color: palette.accent, fontWeight: '600' }}>{t('auth.backToLogin')}</Text>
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
  },
  title: {
    fontSize: 26,
    fontWeight: '700',
    letterSpacing: -0.4,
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
