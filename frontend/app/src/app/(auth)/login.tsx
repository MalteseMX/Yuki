import { useRouter } from 'expo-router';
import { useRef, useState, useSyncExternalStore } from 'react';
import { Image, ScrollView, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { BentoCard } from '@/components/glass/bento-card';
import { GlassModal, MODAL_INNER_RADIUS } from '@/components/glass/glass-modal';
import { GlassStage } from '@/components/glass/glass-stage';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text, type AppTextInputHandle } from '@/components/ui/app-text';
import { GroupedInputRow } from '@/components/ui/glass-input';
import { ImeAwareView } from '@/components/ui/ime-provider';
import { ApiError, getApiBaseUrl, subscribeApiBaseUrl } from '@/lib/api/client';
import { useAppTranslation } from '@/lib/i18n/provider';
import { useAuth } from '@/stores/auth-store';
import { useAppTheme } from '@/theme/theme-provider';
import { Radii } from '@/theme/tokens';

const YUKI_LOGO = require('../../../assets/images/icon.png');

function formatServerDisplay(url: string): string {
  return url.replace(/^https?:\/\//i, '');
}

export default function LoginScreen() {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();
  const { login } = useAuth();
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

  const handleLogin = async () => {
    const idTrim = identifier.trim();
    if (!idTrim || !password) {
      setErrorMsg(t('auth.loginMissing'));
      return;
    }
    setErrorMsg('');
    setSubmitting(true);
    try {
      await login(idTrim, password);
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('auth.loginFailed'));
    } finally {
      setSubmitting(false);
    }
  };

  const handleOpenServerConfig = () => {
    setMenuOpen(false);
    router.push('/(auth)/server');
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
    marginTop: 22,
    alignSelf: 'center',
    padding: 8,
  },
  switchText: {
    fontSize: 14,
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
