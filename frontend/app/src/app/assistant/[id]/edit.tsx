import * as ImagePicker from 'expo-image-picker';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { useEffect, useState } from 'react';
import { ActivityIndicator, ScrollView, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { BentoCard } from '@/components/glass/bento-card';
import { GlassConfirmModal } from '@/components/glass/glass-modal';
import { GlassStage } from '@/components/glass/glass-stage';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { showAppToast } from '@/components/glass/toast-host';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { AvatarBadge } from '@/components/ui/avatar-badge';
import { GroupedInputRow, SegmentedPills } from '@/components/ui/glass-input';
import { ImeAwareView } from '@/components/ui/ime-provider';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import {
  effortToThinkingStyle,
  getThinkingStyleOptions,
  thinkingStyleToEffort,
  type ThinkingStyle,
} from '@/lib/formatters/chat';
import { useChatActions, useChatAssistants } from '@/stores/chat-store';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

const CARD_PAD = 14;
const CARD_INNER_RADIUS = concentric(Radii.card, CARD_PAD);

export default function EditAssistantScreen() {
  const { t } = useAppTranslation();
  const { id } = useLocalSearchParams<{ id: string }>();
  const assistantId = Array.isArray(id) ? id[0] : id;
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { palette } = useAppTheme();
  const { assistants } = useChatAssistants();
  const { upsertAssistantLocal } = useChatActions();

  const existing = assistants.find((a) => a.id === assistantId);

  const [name, setName] = useState(existing?.name ?? '');
  const [bio, setBio] = useState(existing?.bio ?? '');
  const [prompt, setPrompt] = useState(existing?.systemPrompt ?? '');
  const [avatarAssetId, setAvatarAssetId] = useState<string | null>(existing?.avatarAssetId ?? null);
  const [avatarLocalUri, setAvatarLocalUri] = useState<string | null>(null);
  const [uploadingAvatar, setUploadingAvatar] = useState(false);
  const [thinking, setThinking] = useState<ThinkingStyle>(
    effortToThinkingStyle(existing?.modelConfig?.reasoningEffort),
  );
  const [loadingExisting, setLoadingExisting] = useState(!existing && Boolean(assistantId));
  const [discardOpen, setDiscardOpen] = useState(false);
  const [errorMsg, setErrorMsg] = useState('');
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (existing || !assistantId) return;
    let active = true;
    yukiApi
      .getAssistant(assistantId)
      .then((a) => {
        if (!active) return;
        setName(a.name);
        setBio(a.bio);
        setPrompt(a.systemPrompt);
        setAvatarAssetId(a.avatarAssetId ?? null);
        setThinking(effortToThinkingStyle(a.modelConfig?.reasoningEffort));
      })
      .catch(() => {
        if (active) setErrorMsg(t('assistant.loadFailed'));
      })
      .finally(() => {
        if (active) setLoadingExisting(false);
      });
    return () => {
      active = false;
    };
  }, [assistantId, existing, t]);

  const handlePickAvatar = async () => {
    if (uploadingAvatar) return;
    try {
      const res = await ImagePicker.launchImageLibraryAsync({
        mediaTypes: ['images'],
        allowsEditing: true,
        aspect: [1, 1],
        quality: 0.85,
      });
      if (res.canceled || !res.assets?.[0]) return;
      const asset = res.assets[0];
      setUploadingAvatar(true);
      const uploaded = await yukiApi.uploadMedia({
        uri: asset.uri,
        name: asset.fileName || `avatar-${Date.now()}.jpg`,
        mimeType: asset.mimeType || 'image/jpeg',
        webFile: asset.file,
      });
      setAvatarAssetId(uploaded.id);
      setAvatarLocalUri(asset.uri);
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('chat.attachmentFailed'), 'error');
    } finally {
      setUploadingAvatar(false);
    }
  };

  const hasUnsavedChanges = existing
    ? name !== existing.name ||
      bio !== existing.bio ||
      prompt !== existing.systemPrompt ||
      avatarAssetId !== (existing.avatarAssetId ?? null) ||
      thinking !== effortToThinkingStyle(existing.modelConfig?.reasoningEffort)
    : false;

  const handleBack = () => {
    if (hasUnsavedChanges && !saving) {
      setDiscardOpen(true);
    } else {
      router.back();
    }
  };

  const handleSave = async () => {
    if (!assistantId) return;
    if (!name.trim()) {
      setErrorMsg(t('assistant.nameRequired'));
      return;
    }
    setErrorMsg('');
    setSaving(true);
    try {
      const updated = await yukiApi.updateAssistant(assistantId, {
        name: name.trim(),
        bio: bio.trim(),
        systemPrompt: prompt.trim(),
        avatarAssetId: avatarAssetId,
        modelConfig: {
          ...(existing?.modelConfig ?? {}),
          reasoningEffort: thinkingStyleToEffort(thinking),
        },
      });
      upsertAssistantLocal(updated);
      router.back();
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('common.saveFailed'));
    } finally {
      setSaving(false);
    }
  };

  const topOverlay = (
    <View style={[styles.topBar, { paddingTop: insets.top + 8 }]} pointerEvents="box-none">
      <JellyPressable compact onPress={handleBack}>
        <LiquidGlassSurface
          variant="island"
          radius={Radii.pill}
          floating
          contentStyle={styles.navCircle}
        >
          <AppIcon name="back" size={20} color={palette.text} />
        </LiquidGlassSurface>
      </JellyPressable>

      <LiquidGlassSurface
        variant="island"
        radius={Radii.pill}
        floating
        contentStyle={styles.titlePill}
      >
        <Text style={[styles.titlePillText, { color: palette.text }]}>{t('assistant.edit')}</Text>
      </LiquidGlassSurface>

      <View style={styles.navPlaceholder} />
    </View>
  );

  return (
    <GlassStage overlay={topOverlay}>
      <ImeAwareView style={styles.flex}>
        {loadingExisting ? (
          <View style={styles.centerLoading}>
            <ActivityIndicator size="small" color={palette.accent} />
          </View>
        ) : (
        <ScrollView
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={{
            paddingTop: insets.top + 68,
            paddingHorizontal: 16,
            paddingBottom: insets.bottom + 36,
            gap: 14,
          }}
        >
          <View style={styles.avatarHero}>
            <JellyPressable onPress={() => void handlePickAvatar()} disabled={uploadingAvatar}>
              <View style={styles.avatarWrap}>
                <AvatarBadge
                  name={name || t('chat.assistant')}
                  seed={assistantId}
                  imageUrl={avatarLocalUri}
                  assetId={avatarAssetId}
                  size={84}
                />
                {uploadingAvatar ? (
                  <View style={styles.avatarBusy}>
                    <ActivityIndicator size="small" color="#FFFFFF" />
                  </View>
                ) : null}
              </View>
            </JellyPressable>
            <JellyPressable compact onPress={() => void handlePickAvatar()} disabled={uploadingAvatar}>
              <Text style={[styles.changeAvatarText, { color: palette.accent }]}>
                {t('assistant.changeAvatar')}
              </Text>
            </JellyPressable>
          </View>

          <BentoCard padding={0} radius={Radii.card}>
            <GroupedInputRow label={t('assistant.name')} value={name} onChangeText={setName} />
            <GroupedInputRow label={t('assistant.description')} value={bio} onChangeText={setBio} />
            <GroupedInputRow
              label={t('assistant.personality')}
              multiline
              value={prompt}
              onChangeText={setPrompt}
              isLast
            />
          </BentoCard>

          <BentoCard padding={CARD_PAD} contentStyle={styles.stack}>
            <Text style={[styles.subLabel, { color: palette.textSecondary }]}>{t('assistant.thinking')}</Text>
            <SegmentedPills
              options={getThinkingStyleOptions(t)}
              value={thinking}
              onChange={setThinking}
              outerRadius={CARD_INNER_RADIUS}
            />
          </BentoCard>

          {errorMsg ? (
            <Text style={[styles.errorText, { color: palette.danger }]}>{errorMsg}</Text>
          ) : null}

          <JellyPressable
            onPress={() => void handleSave()}
            disabled={saving || uploadingAvatar}
            haptic="medium"
            style={styles.submitWrap}
          >
            <View style={[styles.submitBtn, { backgroundColor: palette.accentFill }]}>
              <Text style={styles.submitText}>{saving ? t('common.saving') : t('common.save')}</Text>
            </View>
          </JellyPressable>
        </ScrollView>
        )}
      </ImeAwareView>

      <GlassConfirmModal
        visible={discardOpen}
        title={t('common.discardChangesTitle')}
        message={t('common.discardChangesMessage')}
        confirmText={t('common.discard')}
        cancelText={t('common.keepEditing')}
        onConfirm={() => {
          setDiscardOpen(false);
          router.back();
        }}
        onCancel={() => setDiscardOpen(false)}
      />
    </GlassStage>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  centerLoading: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  avatarHero: {
    alignItems: 'center',
    gap: 8,
    marginBottom: 4,
  },
  avatarWrap: {
    position: 'relative',
  },
  avatarBusy: {
    position: 'absolute',
    top: 0,
    right: 0,
    bottom: 0,
    left: 0,
    borderRadius: 42,
    backgroundColor: 'rgba(0,0,0,0.4)',
    alignItems: 'center',
    justifyContent: 'center',
  },
  changeAvatarText: {
    fontSize: 14,
    fontWeight: '600',
  },
  topBar: {
    position: 'absolute',
    top: 0,
    left: 0,
    right: 0,
    paddingHorizontal: 14,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    zIndex: 20,
  },
  navCircle: {
    width: 44,
    height: 44,
    alignItems: 'center',
    justifyContent: 'center',
  },
  navPlaceholder: {
    width: 44,
  },
  titlePill: {
    paddingHorizontal: 18,
    height: 40,
    alignItems: 'center',
    justifyContent: 'center',
  },
  titlePillText: {
    fontSize: 15,
    fontWeight: '700',
  },
  stack: {
    gap: 10,
  },
  subLabel: {
    fontSize: 12.5,
    fontWeight: '600',
  },
  errorText: {
    fontSize: 13,
    textAlign: 'center',
  },
  submitWrap: {
    marginTop: 4,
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
});
