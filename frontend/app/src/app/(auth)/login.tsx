import { useRouter } from 'expo-router';
import * as WebBrowser from 'expo-web-browser';
import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { Image, ScrollView, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { BentoCard } from '@/components/glass/bento-card';
import { GlassModal, MODAL_INNER_RADIUS } from '@/components/glass/glass-modal';
import { GlassStage } from '@/components/glass/glass-stage';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { showAppToast } from '@/components/glass/toast-host';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text, type AppTextInputHandle } from '@/components/ui/app-text';
import { GlassInput, GroupedInputRow } from '@/components/ui/glass-input';
import { ImeAwareView } from '@/components/ui/ime-provider';
import { ApiError, getApiBaseUrl, subscribeApiBaseUrl } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import { useAuth } from '@/stores/auth-store';
import { useAppTheme } from '@/theme/theme-provider';
import { Radii } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

const YUKI_LOGO = require('../../../assets/images/icon.png');
const OAUTH_REDIRECT_URI = 'yuki://auth/oauth-callback';

function formatServerDisplay(url: string): string {
  return url.replace(/^https?:\/\//i, '');
}

function parseQueryParam(rawUrl: string, key: string): string | null {
  try {
    const parsed = new URL(rawUrl);
    return parsed.searchParams.get(key);
  } catch {
    const queryIndex = rawUrl.indexOf('?');
    if (queryIndex < 0) return null;
    const params = new URLSearchParams(rawUrl.slice(queryIndex + 1));
    return params.get(key);
  }
}

export default function LoginScreen() {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();
  const { login, completeMfaLogin, completeOAuthExchange } = useAuth();
  const router = useRouter();
  const insets = useSafeAreaInsets();

  const [identifier, setIdentifier] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [errorMsg, setErrorMsg] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);
  const passwordInputRef = useRef<AppTextInputHandle>(null);
  const serverUrl = useSyncExternalStore(subscribeApiBaseUrl, getApiBaseUrl, getApiBaseUrl);

  // OAuth2 providers enabled on server
  const [oauthProviders, setOauthProviders] = useState<string[]>([]);
  const [oauthBusy, setOauthBusy] = useState<string | null>(null);

  // TOTP / MFA second step
  const [mfaToken, setMfaToken] = useState<string | null>(null);
  const [mfaCode, setMfaCode] = useState('');
  const [mfaError, setMfaError] = useState('');
  const [mfaSubmitting, setMfaSubmitting] = useState(false);

  // Forgot / Reset password modal
  const [resetOpen, setResetOpen] = useState(false);
  const [resetStep, setResetStep] = useState<'request' | 'confirm'>('request');
  const [resetEmail, setResetEmail] = useState('');
  const [resetCode, setResetCode] = useState('');
  const [resetPassword, setResetPassword] = useState('');
  const [resetError, setResetError] = useState('');
  const [resetBusy, setResetBusy] = useState(false);

  useEffect(() => {
    let active = true;
    yukiApi
      .listOAuthProviders()
      .then((res) => {
        if (active) setOauthProviders(res.providers ?? []);
      })
      .catch(() => {
        if (active) setOauthProviders([]);
      });
    return () => {
      active = false;
    };
  }, [serverUrl]);

  const handleLogin = async () => {
    const idTrim = identifier.trim();
    if (!idTrim || !password) {
      setErrorMsg(t('auth.loginMissing'));
      return;
    }
    setErrorMsg('');
    setSubmitting(true);
    try {
      const res = await login(idTrim, password);
      if (res.mfaRequired && res.mfaToken) {
        setMfaToken(res.mfaToken);
        setMfaCode('');
        setMfaError('');
      }
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('auth.loginFailed'));
    } finally {
      setSubmitting(false);
    }
  };

  const handleVerifyMfa = async () => {
    if (!mfaToken) return;
    const trimmed = mfaCode.trim();
    if (!trimmed) {
      setMfaError(t('auth.mfaCodeRequired'));
      return;
    }
    setMfaError('');
    setMfaSubmitting(true);
    try {
      await completeMfaLogin(mfaToken, trimmed);
      setMfaToken(null);
      setMfaCode('');
    } catch (err) {
      setMfaError(err instanceof ApiError ? err.message : t('auth.mfaInvalid'));
    } finally {
      setMfaSubmitting(false);
    }
  };

  const handleOAuthLogin = async (provider: string) => {
    if (oauthBusy) return;
    setErrorMsg('');
    setOauthBusy(provider);
    try {
      const { authorizeUrl } = await yukiApi.startOAuthLogin(provider, OAUTH_REDIRECT_URI);
      const authResult = await WebBrowser.openAuthSessionAsync(authorizeUrl, OAUTH_REDIRECT_URI);
      if (authResult.type !== 'success' || !authResult.url) {
        return;
      }
      const code = parseQueryParam(authResult.url, 'code');
      if (!code) {
        setErrorMsg(t('auth.oauthFailed'));
        return;
      }
      const res = await completeOAuthExchange(code);
      if (res.mfaRequired && res.mfaToken) {
        setMfaToken(res.mfaToken);
        setMfaCode('');
        setMfaError('');
      }
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('auth.oauthFailed'));
    } finally {
      setOauthBusy(null);
    }
  };

  const openResetModal = () => {
    setResetStep('request');
    setResetEmail(identifier.includes('@') ? identifier.trim() : '');
    setResetCode('');
    setResetPassword('');
    setResetError('');
    setResetOpen(true);
  };

  const handleSendResetCode = async () => {
    const emailTrim = resetEmail.trim();
    if (!emailTrim) {
      setResetError(t('error.email'));
      return;
    }
    setResetError('');
    setResetBusy(true);
    try {
      await yukiApi.forgotPassword(emailTrim);
      setResetStep('confirm');
      showAppToast(t('auth.resetCodeSent'), 'success');
    } catch (err) {
      setResetError(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setResetBusy(false);
    }
  };

  const handleConfirmResetPassword = async () => {
    const emailTrim = resetEmail.trim();
    const codeTrim = resetCode.trim();
    if (!codeTrim) {
      setResetError(t('auth.resetCodeRequired'));
      return;
    }
    if (resetPassword.length < 6) {
      setResetError(t('error.passwordLength'));
      return;
    }
    setResetError('');
    setResetBusy(true);
    try {
      await yukiApi.resetPassword(emailTrim, codeTrim, resetPassword);
      setResetOpen(false);
      setIdentifier(emailTrim);
      setPassword('');
      showAppToast(t('auth.resetSuccess'), 'success');
    } catch (err) {
      setResetError(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setResetBusy(false);
    }
  };

  const handleOpenServerConfig = () => {
    setMenuOpen(false);
    router.push('/(auth)/server');
  };

  const providerLabel = (provider: string) => {
    if (provider === 'github') return t('auth.continueGithub');
    if (provider === 'linuxdo') return t('auth.continueLinuxdo');
    return provider;
  };

  const topOverlay = (
    <View style={[styles.topBar, { paddingTop: insets.top + 8 }]} pointerEvents="box-none">
      <View style={styles.topSpacer} />
      <JellyPressable compact onPress={() => setMenuOpen(true)}>
        <LiquidGlassSurface
          variant="island"
          radius={Radii.pill}
          floating
          contentStyle={styles.navCircle}
        >
          <AppIcon name="more" size={20} color={palette.text} />
        </LiquidGlassSurface>
      </JellyPressable>
    </View>
  );

  return (
    <GlassStage overlay={topOverlay}>
      <ImeAwareView style={styles.flex}>
        <ScrollView
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={[
            styles.scrollContent,
            { paddingTop: insets.top + 64, paddingBottom: insets.bottom + 32 },
          ]}
        >
          <View style={styles.brandBlock}>
            <Image
              source={YUKI_LOGO}
              style={styles.logoImage}
              accessibilityLabel="Yuki"
            />
            <Text style={[styles.title, { color: palette.text }]}>Yuki</Text>
          </View>

          <View style={styles.formContainer}>
            <BentoCard padding={0} radius={Radii.card}>
              <GroupedInputRow
                label={t('auth.account')}
                icon="mail"
                placeholder={t('auth.usernameOrEmail')}
                autoCapitalize="none"
                autoCorrect={false}
                returnKeyType="next"
                onSubmitEditing={() => passwordInputRef.current?.focus()}
                value={identifier}
                onChangeText={setIdentifier}
              />

              <GroupedInputRow
                inputRef={passwordInputRef}
                label={t('auth.password')}
                icon="lock"
                placeholder={t('auth.enterPassword')}
                secureTextEntry={!showPassword}
                returnKeyType="done"
                value={password}
                onChangeText={setPassword}
                onSubmitEditing={() => void handleLogin()}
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

            <View style={styles.forgotRow}>
              <JellyPressable compact onPress={openResetModal}>
                <Text style={[styles.forgotText, { color: palette.accent }]}>
                  {t('auth.forgotPassword')}
                </Text>
              </JellyPressable>
            </View>

            {errorMsg ? (
              <Text style={[styles.errorText, { color: palette.danger }]}>{errorMsg}</Text>
            ) : null}

            <JellyPressable
              onPress={() => void handleLogin()}
              disabled={submitting}
              haptic="medium"
            >
              <View style={[styles.submitBtn, { backgroundColor: palette.accentFill }]}>
                <Text style={styles.submitText}>
                  {submitting ? t('auth.signingIn') : t('auth.login')}
                </Text>
              </View>
            </JellyPressable>

            {oauthProviders.length > 0 ? (
              <View style={styles.oauthBlock}>
                <View style={styles.dividerRow}>
                  <View style={[styles.dividerLine, { backgroundColor: palette.fillSubtle }]} />
                  <Text style={[styles.dividerLabel, { color: palette.textTertiary }]}>
                    {t('auth.orContinueWith')}
                  </Text>
                  <View style={[styles.dividerLine, { backgroundColor: palette.fillSubtle }]} />
                </View>

                <View style={styles.oauthButtons}>
                  {oauthProviders.map((provider) => (
                    <JellyPressable
                      key={provider}
                      onPress={() => void handleOAuthLogin(provider)}
                      disabled={oauthBusy !== null}
                      haptic="light"
                    >
                      <View
                        style={[
                          styles.oauthBtn,
                          {
                            backgroundColor: palette.cardSurface,
                          },
                        ]}
                      >
                        <AppIcon
                          name={provider === 'github' ? 'code' : 'globe'}
                          size={18}
                          color={palette.text}
                        />
                        <Text style={[styles.oauthBtnText, { color: palette.text }]}>
                          {oauthBusy === provider ? t('auth.signingIn') : providerLabel(provider)}
                        </Text>
                      </View>
                    </JellyPressable>
                  ))}
                </View>
              </View>
            ) : null}
          </View>

          <JellyPressable
            onPress={() => router.replace('/(auth)/register')}
            style={styles.switchBtn}
          >
            <Text style={[styles.switchText, { color: palette.textSecondary }]}>
              {t('auth.noAccount')}{' '}
              <Text style={{ color: palette.accent, fontWeight: '600' }}>
                {t('auth.createAccount')}
              </Text>
            </Text>
          </JellyPressable>
        </ScrollView>
      </ImeAwareView>

      {/* MFA 2FA Verification Modal */}
      <GlassModal
        visible={mfaToken !== null}
        onClose={() => {
          if (!mfaSubmitting) setMfaToken(null);
        }}
        dismissible={!mfaSubmitting}
        position="bottom"
      >
        <View style={styles.modalStack}>
          <Text style={[styles.modalTitle, { color: palette.text }]}>{t('auth.mfaTitle')}</Text>
          <Text style={[styles.modalHint, { color: palette.textSecondary }]}>
            {t('auth.mfaDesc')}
          </Text>
          <GlassInput
            label={t('auth.mfaCodeLabel')}
            value={mfaCode}
            onChangeText={setMfaCode}
            placeholder={t('auth.mfaCodePlaceholder')}
            autoCapitalize="characters"
            autoCorrect={false}
          />
          {mfaError ? (
            <Text style={[styles.errorText, { color: palette.danger }]}>{mfaError}</Text>
          ) : null}
          <JellyPressable
            onPress={() => void handleVerifyMfa()}
            disabled={mfaSubmitting}
            haptic="medium"
          >
            <View style={[styles.modalPrimaryBtn, { backgroundColor: palette.accentFill }]}>
              <Text style={styles.submitText}>
                {mfaSubmitting ? t('auth.signingIn') : t('common.confirm')}
              </Text>
            </View>
          </JellyPressable>
        </View>
      </GlassModal>

      {/* Forgot / Reset Password Modal */}
      <GlassModal
        visible={resetOpen}
        onClose={() => {
          if (!resetBusy) setResetOpen(false);
        }}
        dismissible={!resetBusy}
        position="bottom"
      >
        <View style={styles.modalStack}>
          <Text style={[styles.modalTitle, { color: palette.text }]}>
            {t('auth.forgotPasswordTitle')}
          </Text>
          {resetStep === 'request' ? (
            <>
              <Text style={[styles.modalHint, { color: palette.textSecondary }]}>
                {t('auth.forgotPasswordHint')}
              </Text>
              <GlassInput
                label={t('auth.email')}
                value={resetEmail}
                onChangeText={setResetEmail}
                placeholder={t('auth.email')}
                keyboardType="email-address"
                autoCapitalize="none"
                autoCorrect={false}
              />
              {resetError ? (
                <Text style={[styles.errorText, { color: palette.danger }]}>{resetError}</Text>
              ) : null}
              <JellyPressable
                onPress={() => void handleSendResetCode()}
                disabled={resetBusy}
                haptic="medium"
              >
                <View style={[styles.modalPrimaryBtn, { backgroundColor: palette.accentFill }]}>
                  <Text style={styles.submitText}>
                    {resetBusy ? t('error.processing') : t('auth.sendResetCode')}
                  </Text>
                </View>
              </JellyPressable>
            </>
          ) : (
            <>
              <Text style={[styles.modalHint, { color: palette.textSecondary }]}>
                {t('auth.resetCodeSentHint', { email: resetEmail })}
              </Text>
              <GlassInput
                label={t('auth.verificationCode')}
                value={resetCode}
                onChangeText={setResetCode}
                placeholder="123456"
                keyboardType="number-pad"
                autoCorrect={false}
              />
              <GlassInput
                label={t('security.newPassword')}
                value={resetPassword}
                onChangeText={setResetPassword}
                placeholder={t('auth.passwordHint')}
                secureTextEntry
              />
              {resetError ? (
                <Text style={[styles.errorText, { color: palette.danger }]}>{resetError}</Text>
              ) : null}
              <JellyPressable
                onPress={() => void handleConfirmResetPassword()}
                disabled={resetBusy}
                haptic="medium"
              >
                <View style={[styles.modalPrimaryBtn, { backgroundColor: palette.accentFill }]}>
                  <Text style={styles.submitText}>
                    {resetBusy ? t('error.processing') : t('auth.resetPasswordSubmit')}
                  </Text>
                </View>
              </JellyPressable>
            </>
          )}
        </View>
      </GlassModal>

      <GlassModal visible={menuOpen} onClose={() => setMenuOpen(false)}>
        <View style={styles.menuSheet}>
          <JellyPressable onPress={handleOpenServerConfig}>
            <View style={styles.menuRow}>
              <View style={[styles.menuIconWrap, { backgroundColor: palette.accentSoft }]}>
                <AppIcon name="globe" size={18} color={palette.accent} />
              </View>
              <View style={styles.menuTextCol}>
                <Text style={[styles.menuTitle, { color: palette.text }]}>
                  {t('auth.serverAddress')}
                </Text>
                <Text
                  numberOfLines={1}
                  style={[styles.menuSubtitle, { color: palette.textSecondary }]}
                >
                  {formatServerDisplay(serverUrl)}
                </Text>
              </View>
              <AppIcon name="chevron-right" size={18} color={palette.textTertiary} />
            </View>
          </JellyPressable>

          <JellyPressable onPress={() => setMenuOpen(false)}>
            <View style={[styles.cancelRow, { backgroundColor: palette.fillSubtle }]}>
              <Text style={[styles.cancelText, { color: palette.text }]}>{t('common.cancel')}</Text>
            </View>
          </JellyPressable>
        </View>
      </GlassModal>
    </GlassStage>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  topBar: {
    position: 'absolute',
    top: 0,
    left: 0,
    right: 0,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 16,
  },
  topSpacer: {
    width: 42,
    height: 42,
  },
  navCircle: {
    width: 42,
    height: 42,
    alignItems: 'center',
    justifyContent: 'center',
  },
  scrollContent: {
    flexGrow: 1,
    justifyContent: 'center',
    paddingHorizontal: 20,
  },
  brandBlock: {
    alignItems: 'center',
    marginBottom: 28,
    gap: 12,
  },
  logoImage: {
    width: 68,
    height: 68,
    borderRadius: 18,
  },
  title: {
    fontSize: 30,
    fontWeight: '700',
    letterSpacing: -0.5,
  },
  formContainer: {
    width: '100%',
    maxWidth: 420,
    alignSelf: 'center',
    gap: 14,
  },
  forgotRow: {
    alignItems: 'flex-end',
    marginTop: -4,
  },
  forgotText: {
    fontSize: 13.5,
    fontWeight: '600',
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
  modalPrimaryBtn: {
    height: 48,
    borderRadius: MODAL_INNER_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  submitText: {
    color: '#FFFFFF',
    fontSize: 16,
    fontWeight: '600',
  },
  oauthBlock: {
    marginTop: 4,
    gap: 12,
  },
  dividerRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
  },
  dividerLine: {
    flex: 1,
    height: StyleSheet.hairlineWidth,
  },
  dividerLabel: {
    fontSize: 12.5,
  },
  oauthButtons: {
    gap: 10,
  },
  oauthBtn: {
    height: 46,
    borderRadius: Radii.control,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 8,
  },
  oauthBtnText: {
    fontSize: 15,
    fontWeight: '600',
  },
  switchBtn: {
    marginTop: 22,
    alignSelf: 'center',
    padding: 8,
  },
  switchText: {
    fontSize: 14,
  },
  modalStack: {
    gap: 14,
  },
  modalTitle: {
    fontSize: 18,
    fontWeight: '700',
    textAlign: 'center',
  },
  modalHint: {
    fontSize: 13.5,
    lineHeight: 20,
    textAlign: 'center',
  },
  menuSheet: {
    gap: 10,
  },
  menuRow: {
    minHeight: 54,
    paddingHorizontal: 4,
    paddingVertical: 8,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
  },
  menuIconWrap: {
    width: 34,
    height: 34,
    borderRadius: MODAL_INNER_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  menuTextCol: {
    flex: 1,
    gap: 2,
  },
  menuTitle: {
    fontSize: 15.5,
    fontWeight: '600',
  },
  menuSubtitle: {
    fontSize: 12.5,
  },
  cancelRow: {
    height: 48,
    borderRadius: MODAL_INNER_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  cancelText: {
    fontSize: 15.5,
    fontWeight: '600',
  },
});
