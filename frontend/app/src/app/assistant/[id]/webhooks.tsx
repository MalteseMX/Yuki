import * as Clipboard from 'expo-clipboard';
import { useFocusEffect, useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useState } from 'react';
import {
  ActivityIndicator,
  Pressable,
  RefreshControl,
  ScrollView,
  StyleSheet,
  Switch,
  View,
} from 'react-native';
import ReanimatedSwipeable from 'react-native-gesture-handler/ReanimatedSwipeable';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { BentoCard } from '@/components/glass/bento-card';
import {
  GlassConfirmModal,
  GlassModal,
  MODAL_INNER_RADIUS,
} from '@/components/glass/glass-modal';
import { GlassStage } from '@/components/glass/glass-stage';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { showAppToast } from '@/components/glass/toast-host';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { GlassInput } from '@/components/ui/glass-input';
import { ApiError, getApiBaseUrl } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import { formatRelativeTime } from '@/lib/formatters/chat';
import { hapticSuccess, hapticTap, hapticToggle } from '@/lib/haptics';
import { useAppTranslation } from '@/lib/i18n/provider';
import type { AssistantWebhook } from '@/lib/types/api';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii } from '@/theme/tokens';

const CARD_PAD = 14;
const INNER_RADIUS = concentric(Radii.card, CARD_PAD);

function buildFullWebhookUrl(wh: AssistantWebhook): string {
  const base = getApiBaseUrl().replace(/\/+$/, '');
  if (wh.path) {
    return `${base}${wh.path.startsWith('/') ? wh.path : `/${wh.path}`}`;
  }
  if (wh.token) {
    return `${base}/api/v1/webhooks/in/${wh.token}`;
  }
  return `${base}/api/v1/webhooks/in/${wh.token_prefix}…`;
}

export default function AssistantWebhooksScreen() {
  const { t, locale } = useAppTranslation();
  const { id } = useLocalSearchParams<{ id: string }>();
  const assistantId = Array.isArray(id) ? id[0] : id;
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { palette } = useAppTheme();

  const [items, setItems] = useState<AssistantWebhook[]>([]);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);

  const [editorOpen, setEditorOpen] = useState(false);
  const [editing, setEditing] = useState<AssistantWebhook | null>(null);
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [formError, setFormError] = useState('');
  const [saving, setSaving] = useState(false);

  const [rotateTarget, setRotateTarget] = useState<AssistantWebhook | null>(null);
  const [rotating, setRotating] = useState(false);

  const [deleteTarget, setDeleteTarget] = useState<AssistantWebhook | null>(null);
  const [deleting, setDeleting] = useState(false);

  const loadList = useCallback(
    async (isRefresh = false) => {
      if (!assistantId) return;
      if (isRefresh) setRefreshing(true);
      try {
        const res = await yukiApi.listWebhooks(assistantId);
        setItems(res.items ?? []);
      } catch (err) {
        showAppToast(err instanceof ApiError ? err.message : t('webhook.loadFailed'), 'error');
      } finally {
        setLoading(false);
        setRefreshing(false);
      }
    },
    [assistantId, t],
  );

  useFocusEffect(
    useCallback(() => {
      void loadList(false);
    }, [loadList]),
  );

  const openCreate = () => {
    setEditing(null);
    setName('');
    setDescription('');
    setFormError('');
    setEditorOpen(true);
  };

  const openEdit = (wh: AssistantWebhook) => {
    setEditing(wh);
    setName(wh.name);
    setDescription(wh.description ?? '');
    setFormError('');
    setEditorOpen(true);
  };

  const handleSave = async () => {
    if (!assistantId || saving) return;
    const trimmedName = name.trim();
    if (!trimmedName) {
      setFormError(t('webhook.nameRequired'));
      return;
    }
    setSaving(true);
    setFormError('');
    try {
      if (editing) {
        const updated = await yukiApi.updateWebhook(editing.id, {
          name: trimmedName,
          description: description.trim(),
        });
        setItems((prev) => prev.map((w) => (w.id === updated.id ? updated : w)));
      } else {
        const created = await yukiApi.createWebhook(assistantId, {
          name: trimmedName,
          description: description.trim(),
        });
        setItems((prev) => [created, ...prev]);
      }
      hapticSuccess();
      setEditorOpen(false);
    } catch (err) {
      setFormError(err instanceof ApiError ? err.message : t('common.saveFailed'));
    } finally {
      setSaving(false);
    }
  };

  const handleToggleEnabled = async (wh: AssistantWebhook, next: boolean) => {
    if (wh.disabled_by_admin) return;
    hapticToggle(next);
    setItems((prev) => prev.map((w) => (w.id === wh.id ? { ...w, enabled: next } : w)));
    try {
      const updated = await yukiApi.updateWebhook(wh.id, { enabled: next });
      setItems((prev) => prev.map((w) => (w.id === updated.id ? updated : w)));
    } catch (err) {
      setItems((prev) => prev.map((w) => (w.id === wh.id ? { ...w, enabled: !next } : w)));
      showAppToast(err instanceof ApiError ? err.message : t('common.saveFailed'), 'error');
    }
  };

  const handleCopyUrl = async (wh: AssistantWebhook) => {
    const fullUrl = buildFullWebhookUrl(wh);
    await Clipboard.setStringAsync(fullUrl);
    hapticTap();
    showAppToast(t('webhook.copied'), 'success');
  };

  const handleRotate = async () => {
    if (!rotateTarget || rotating) return;
    setRotating(true);
    try {
      const updated = await yukiApi.rotateWebhook(rotateTarget.id);
      setItems((prev) => prev.map((w) => (w.id === updated.id ? updated : w)));
      setRotateTarget(null);
      hapticSuccess();
      showAppToast(t('webhook.rotated'), 'success');
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('error.requestFailed'), 'error');
    } finally {
      setRotating(false);
    }
  };

  const handleDelete = async () => {
    if (!deleteTarget || deleting) return;
    setDeleting(true);
    try {
      await yukiApi.deleteWebhook(deleteTarget.id);
      setItems((prev) => prev.filter((w) => w.id !== deleteTarget.id));
      setDeleteTarget(null);
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.deleteFailed'), 'error');
    } finally {
      setDeleting(false);
    }
  };

  const topOverlay = (
    <View style={[styles.topBar, { paddingTop: insets.top + 8 }]} pointerEvents="box-none">
      <JellyPressable compact onPress={() => router.back()}>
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
        <Text style={[styles.titlePillText, { color: palette.text }]}>{t('webhook.title')}</Text>
      </LiquidGlassSurface>

      <JellyPressable compact onPress={openCreate}>
        <LiquidGlassSurface
          variant="island"
          radius={Radii.pill}
          floating
          contentStyle={styles.navCircle}
        >
          <AppIcon name="plus" size={20} color={palette.accent} />
        </LiquidGlassSurface>
      </JellyPressable>
    </View>
  );

  return (
    <GlassStage overlay={topOverlay}>
      <ScrollView
        contentContainerStyle={{
          paddingTop: insets.top + 68,
          paddingHorizontal: 16,
          paddingBottom: insets.bottom + 36,
          gap: 12,
          flexGrow: 1,
        }}
        refreshControl={
          <RefreshControl
            refreshing={refreshing}
            onRefresh={() => void loadList(true)}
            tintColor={palette.accent}
          />
        }
      >
        {loading ? (
          <View style={styles.centerPad}>
            <ActivityIndicator size="small" color={palette.accent} />
          </View>
        ) : items.length === 0 ? (
          <View style={styles.emptyBox}>
            <View style={[styles.emptyIcon, { backgroundColor: palette.accentSoft }]}>
              <AppIcon name="link" size={26} color={palette.accent} />
            </View>
            <Text style={[styles.emptyTitle, { color: palette.text }]}>{t('webhook.empty')}</Text>

            <JellyPressable onPress={openCreate} haptic="medium">
              <View style={[styles.emptyBtn, { backgroundColor: palette.accent }]}>
                <AppIcon name="plus" size={16} color="#FFFFFF" />
                <Text style={styles.emptyBtnText}>{t('webhook.addFirst')}</Text>
              </View>
            </JellyPressable>
          </View>
        ) : (
          items.map((wh) => {
            const fullUrl = buildFullWebhookUrl(wh);
            const active = wh.enabled && !wh.disabled_by_admin;
            return (
              <View key={wh.id} style={styles.swipeClip}>
                <ReanimatedSwipeable
                  overshootRight={false}
                  renderRightActions={() => (
                    <Pressable
                      onPress={() => setDeleteTarget(wh)}
                      style={[styles.swipeDelete, { backgroundColor: palette.danger }]}
                    >
                      <AppIcon name="trash" size={18} color="#FFFFFF" />
                      <Text style={styles.swipeDeleteText}>{t('common.delete')}</Text>
                    </Pressable>
                  )}
                >
                  <BentoCard
                    padding={CARD_PAD}
                    onPress={() => openEdit(wh)}
                    contentStyle={styles.cardBody}
                  >
                    <View style={styles.cardHeader}>
                      <View
                        style={[
                          styles.iconBox,
                          {
                            backgroundColor: wh.disabled_by_admin
                              ? palette.dangerSoft
                              : active
                                ? palette.accentSoft
                                : palette.fillSecondary,
                          },
                        ]}
                      >
                        <AppIcon
                          name="link"
                          size={18}
                          color={
                            wh.disabled_by_admin
                              ? palette.danger
                              : active
                                ? palette.accent
                                : palette.textTertiary
                          }
                        />
                      </View>

                      <View style={styles.cardTitleWrap}>
                        <View style={styles.nameRow}>
                          <Text
                            numberOfLines={1}
                            style={[styles.cardName, { color: palette.text }]}
                          >
                            {wh.name}
                          </Text>
                          {wh.disabled_by_admin ? (
                            <View
                              style={[styles.statusBadge, { backgroundColor: palette.dangerSoft }]}
                            >
                              <Text style={[styles.statusBadgeText, { color: palette.danger }]}>
                                {t('webhook.adminDisabled')}
                              </Text>
                            </View>
                          ) : null}
                        </View>
                        <Text
                          numberOfLines={1}
                          style={[styles.metaLine, { color: palette.textSecondary }]}
                        >
                          {t('webhook.triggerCount', { count: wh.trigger_count })}
                          {wh.last_triggered_at
                            ? ` · ${formatRelativeTime(wh.last_triggered_at, t, locale)}`
                            : ''}
                        </Text>
                      </View>

                      <Switch
                        value={wh.enabled && !wh.disabled_by_admin}
                        disabled={wh.disabled_by_admin}
                        onValueChange={(val) => void handleToggleEnabled(wh, val)}
                        trackColor={{ false: palette.fillSubtle, true: palette.success }}
                        thumbColor="#FFFFFF"
                      />
                    </View>

                    {wh.description ? (
                      <Text
                        numberOfLines={2}
                        style={[styles.descText, { color: palette.textSecondary }]}
                      >
                        {wh.description}
                      </Text>
                    ) : null}

                    <View style={styles.urlRow}>
                      <Text
                        numberOfLines={1}
                        ellipsizeMode="middle"
                        style={[styles.urlPreview, { color: palette.textTertiary }]}
                      >
                        {fullUrl}
                      </Text>
                      <View style={styles.urlActions}>
                        <JellyPressable compact onPress={() => void handleCopyUrl(wh)}>
                          <View
                            style={[styles.actionChip, { backgroundColor: palette.accentSoft }]}
                          >
                            <AppIcon name="copy" size={14} color={palette.accent} />
                            <Text style={[styles.actionChipText, { color: palette.accent }]}>
                              {t('webhook.copyUrl')}
                            </Text>
                          </View>
                        </JellyPressable>

                        <JellyPressable compact onPress={() => setRotateTarget(wh)}>
                          <View
                            style={[
                              styles.iconActionBtn,
                              { backgroundColor: palette.fillSecondary },
                            ]}
                          >
                            <AppIcon name="refresh" size={15} color={palette.textSecondary} />
                          </View>
                        </JellyPressable>
                      </View>
                    </View>
                  </BentoCard>
                </ReanimatedSwipeable>
              </View>
            );
          })
        )}
      </ScrollView>

      <GlassModal
        visible={editorOpen}
        onClose={() => setEditorOpen(false)}
        position="bottom"
      >
        <ScrollView
          style={styles.modalScroll}
          contentContainerStyle={styles.modalStack}
          keyboardShouldPersistTaps="handled"
        >
          <Text style={[styles.modalTitle, { color: palette.text }]}>
            {editing ? t('webhook.edit') : t('webhook.add')}
          </Text>

          <GlassInput
            label={t('common.name')}
            placeholder={t('webhook.nameHint')}
            value={name}
            onChangeText={setName}
            maxLength={80}
          />

          <GlassInput
            label={t('webhook.hint')}
            placeholder={t('webhook.hintPlaceholder')}
            value={description}
            onChangeText={setDescription}
            multiline
            numberOfLines={3}
            maxLength={1000}
          />

          {formError ? (
            <Text style={[styles.errorText, { color: palette.danger }]}>{formError}</Text>
          ) : null}

          <JellyPressable onPress={() => void handleSave()} disabled={saving} haptic="medium">
            <View style={[styles.saveBtn, { backgroundColor: palette.accent }]}>
              <Text style={styles.saveBtnText}>
                {saving ? t('common.saving') : t('common.save')}
              </Text>
            </View>
          </JellyPressable>
        </ScrollView>
      </GlassModal>

      <GlassConfirmModal
        visible={rotateTarget !== null}
        title={t('webhook.rotateConfirm')}
        message={t('webhook.rotateMessage')}
        confirmText={t('webhook.rotate')}
        loading={rotating}
        onConfirm={() => void handleRotate()}
        onCancel={() => setRotateTarget(null)}
      />

      <GlassConfirmModal
        visible={deleteTarget !== null}
        title={
          deleteTarget
            ? t('common.deleteNamed', { name: deleteTarget.name })
            : t('webhook.delete')
        }
        message={t('webhook.deleteMessage')}
        confirmText={t('common.delete')}
        loading={deleting}
        onConfirm={() => void handleDelete()}
        onCancel={() => setDeleteTarget(null)}
      />
    </GlassStage>
  );
}

const styles = StyleSheet.create({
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
    width: 42,
    height: 42,
    alignItems: 'center',
    justifyContent: 'center',
  },
  titlePill: {
    height: 42,
    paddingHorizontal: 18,
    alignItems: 'center',
    justifyContent: 'center',
  },
  titlePillText: {
    fontSize: 16,
    fontWeight: '600',
  },
  centerPad: {
    paddingTop: 80,
    alignItems: 'center',
  },
  emptyBox: {
    paddingTop: 64,
    alignItems: 'center',
    gap: 16,
  },
  emptyIcon: {
    width: 60,
    height: 60,
    borderRadius: 18,
    alignItems: 'center',
    justifyContent: 'center',
  },
  emptyTitle: {
    fontSize: 16,
    fontWeight: '600',
  },
  emptyBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    height: 44,
    paddingHorizontal: 20,
    borderRadius: Radii.pill,
  },
  emptyBtnText: {
    color: '#FFFFFF',
    fontSize: 15,
    fontWeight: '600',
  },
  swipeClip: {
    borderRadius: Radii.card,
    overflow: 'hidden',
  },
  swipeDelete: {
    width: 84,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 4,
  },
  swipeDeleteText: {
    color: '#FFFFFF',
    fontSize: 12,
    fontWeight: '600',
  },
  cardBody: {
    gap: 10,
  },
  cardHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
  },
  iconBox: {
    width: 38,
    height: 38,
    borderRadius: INNER_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  cardTitleWrap: {
    flex: 1,
    gap: 2,
  },
  nameRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
  },
  cardName: {
    fontSize: 15.5,
    fontWeight: '600',
    flexShrink: 1,
  },
  statusBadge: {
    paddingHorizontal: 7,
    paddingVertical: 2,
    borderRadius: Radii.pill,
  },
  statusBadgeText: {
    fontSize: 11,
    fontWeight: '600',
  },
  metaLine: {
    fontSize: 12.5,
    fontVariant: ['tabular-nums'],
  },
  descText: {
    fontSize: 13.5,
    lineHeight: 19,
  },
  urlRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 10,
  },
  urlPreview: {
    flex: 1,
    fontSize: 12.5,
    fontVariant: ['tabular-nums'],
  },
  urlActions: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
  },
  actionChip: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 5,
    height: 32,
    paddingHorizontal: 11,
    borderRadius: INNER_RADIUS,
  },
  actionChipText: {
    fontSize: 12.5,
    fontWeight: '600',
  },
  iconActionBtn: {
    width: 32,
    height: 32,
    borderRadius: INNER_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  modalScroll: {
    maxHeight: 480,
  },
  modalStack: {
    gap: 14,
  },
  modalTitle: {
    fontSize: 18,
    fontWeight: '700',
  },
  errorText: {
    fontSize: 13,
  },
  saveBtn: {
    height: 48,
    borderRadius: MODAL_INNER_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: 4,
  },
  saveBtnText: {
    color: '#FFFFFF',
    fontSize: 15.5,
    fontWeight: '600',
  },
});
