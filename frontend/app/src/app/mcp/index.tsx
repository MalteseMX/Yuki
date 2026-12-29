import { useRouter } from 'expo-router';
import { useCallback, useEffect, useState } from 'react';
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
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { GlassInput } from '@/components/ui/glass-input';
import { showAppToast } from '@/components/glass/toast-host';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import { hapticToggle } from '@/lib/haptics';
import type { McpServer, ToolSpec } from '@/lib/types/api';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

const CARD_PAD = 14;
const SRV_ICON_RADIUS = concentric(Radii.card, CARD_PAD);

function slugifyServerName(name: string): string {
  return name
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '');
}

export default function McpServersScreen() {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();
  const insets = useSafeAreaInsets();
  const router = useRouter();

  const [servers, setServers] = useState<McpServer[]>([]);
  const [mcpTools, setMcpTools] = useState<ToolSpec[]>([]);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);

  const [editorOpen, setEditorOpen] = useState(false);
  const [editing, setEditing] = useState<McpServer | null>(null);
  const [name, setName] = useState('');
  const [endpoint, setEndpoint] = useState('');
  const [bearerToken, setBearerToken] = useState('');
  const [customHeaderKey, setCustomHeaderKey] = useState('');
  const [customHeaderVal, setCustomHeaderVal] = useState('');
  const [formError, setFormError] = useState('');
  const [saving, setSaving] = useState(false);

  const [deleteTarget, setDeleteTarget] = useState<McpServer | null>(null);
  const [deleting, setDeleting] = useState(false);

  const loadData = useCallback(async (isRefresh = false) => {
    if (isRefresh) setRefreshing(true);
    try {
      const [srvRes, toolRes] = await Promise.all([
        yukiApi.listMcpServers(),
        yukiApi.listTools().catch(() => ({ items: [] })),
      ]);
      setServers(srvRes.items ?? []);
      setMcpTools((toolRes.items ?? []).filter((t) => t.source === 'mcp'));
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('error.requestFailed'), 'error');
    } finally {
      setLoading(false);
      setRefreshing(false);
    }
  }, [t]);

  useEffect(() => {
    let active = true;
    Promise.all([
      yukiApi.listMcpServers(),
      yukiApi.listTools().catch(() => ({ items: [] })),
    ])
      .then(([srvRes, toolRes]) => {
        if (!active) return;
        setServers(srvRes.items ?? []);
        setMcpTools((toolRes.items ?? []).filter((t) => t.source === 'mcp'));
      })
      .catch(() => undefined)
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const openCreate = () => {
    setEditing(null);
    setName('');
    setEndpoint('');
    setBearerToken('');
    setCustomHeaderKey('');
    setCustomHeaderVal('');
    setFormError('');
    setEditorOpen(true);
  };

  const openEdit = (srv: McpServer) => {
    setEditing(srv);
    setName(srv.name);
    setEndpoint(srv.endpointOrCmd);
    setBearerToken('');
    setCustomHeaderKey('');
    setCustomHeaderVal('');
    setFormError('');
    setEditorOpen(true);
  };

  const handleToggleEnabled = async (srv: McpServer, next: boolean) => {
    hapticToggle(next);
    setServers((prev) => prev.map((s) => (s.id === srv.id ? { ...s, enabled: next } : s)));
    try {
      await yukiApi.updateMcpServer(srv.id, { enabled: next });
      const toolRes = await yukiApi.listTools().catch(() => ({ items: [] }));
      setMcpTools((toolRes.items ?? []).filter((t) => t.source === 'mcp'));
    } catch {
      setServers((prev) => prev.map((s) => (s.id === srv.id ? { ...s, enabled: !next } : s)));
    }
  };

  const handleSave = async () => {
    if (!name.trim() || !endpoint.trim()) {
      setFormError(t('mcp.required'));
      return;
    }
    const trimmedUrl = endpoint.trim();
    if (!trimmedUrl.startsWith('http://') && !trimmedUrl.startsWith('https://')) {
      setFormError(t('mcp.urlScheme'));
      return;
    }

    const hasKey = Boolean(customHeaderKey.trim());
    const hasVal = Boolean(customHeaderVal.trim());
    if (hasKey !== hasVal) {
      setFormError(t('mcp.headerIncomplete'));
      return;
    }

    const headers: Record<string, string> = {};
    if (bearerToken.trim()) {
      headers.Authorization = bearerToken.trim().startsWith('Bearer ')
        ? bearerToken.trim()
        : `Bearer ${bearerToken.trim()}`;
    }
    if (hasKey && hasVal) {
      headers[customHeaderKey.trim()] = customHeaderVal.trim();
    }

    setFormError('');
    setSaving(true);
    try {
      if (editing) {
        await yukiApi.updateMcpServer(editing.id, {
          name: name.trim(),
          endpointOrCmd: trimmedUrl,
          headers: Object.keys(headers).length > 0 ? headers : undefined,
        });
      } else {
        await yukiApi.createMcpServer({
          name: name.trim(),
          transport: 'http',
          endpointOrCmd: trimmedUrl,
          headers: Object.keys(headers).length > 0 ? headers : undefined,
          enabled: true,
        });
      }
      setEditorOpen(false);
      await loadData();
    } catch (err) {
      setFormError(err instanceof ApiError ? err.message : t('mcp.saveFailed'));
    } finally {
      setSaving(false);
    }
  };

  const handleDelete = async () => {
    if (!deleteTarget) return;
    setDeleting(true);
    try {
      await yukiApi.deleteMcpServer(deleteTarget.id);
      setServers((prev) => prev.filter((s) => s.id !== deleteTarget.id));
      setDeleteTarget(null);
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.deleteFailed'), 'error');
    } finally {
      setDeleting(false);
    }
  };

  const toolsForServer = (srv: McpServer): string[] => {
    const prefix = `mcp_${slugifyServerName(srv.name)}_`;
    return mcpTools
      .filter((t) => t.name.startsWith(prefix))
      .map((t) => {
        const raw = t.name.slice(prefix.length);
        return raw
          .split(/[_-]+/)
          .filter(Boolean)
          .map((w) => w.charAt(0).toUpperCase() + w.slice(1))
          .join(' ');
      });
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
        <Text style={[styles.titlePillText, { color: palette.text }]}>{t('mcp.custom')}</Text>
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
            onRefresh={() => void loadData(true)}
            tintColor={palette.accent}
          />
        }
      >
        {loading ? (
          <View style={styles.centerPad}>
            <ActivityIndicator size="small" color={palette.accent} />
          </View>
        ) : servers.length === 0 ? (
          <View style={styles.emptyBox}>
            <View style={[styles.emptyIcon, { backgroundColor: palette.purpleSoft }]}>
              <AppIcon name="extension" size={26} color={palette.purple} />
            </View>
            <Text style={[styles.emptyTitle, { color: palette.text }]}>{t('mcp.empty')}</Text>
            <JellyPressable onPress={openCreate}>
              <View style={[styles.emptyBtn, { backgroundColor: palette.accentFill }]}>
                <Text style={styles.emptyBtnText}>{t('mcp.add')}</Text>
              </View>
            </JellyPressable>
          </View>
        ) : (
          servers.map((srv) => {
            const discovered = toolsForServer(srv);
            return (
              <View key={srv.id} style={styles.swipeContainer}>
                <ReanimatedSwipeable
                  friction={2}
                  overshootRight={false}
                  renderRightActions={(_progress, _translation, swipeable) => (
                    <Pressable
                      onPress={() => {
                        swipeable.close();
                        setDeleteTarget(srv);
                      }}
                      style={[styles.swipeDeleteBtn, { backgroundColor: palette.dangerFill }]}
                    >
                      <AppIcon name="trash" size={19} color="#FFFFFF" />
                      <Text style={styles.swipeDeleteText}>{t('common.delete')}</Text>
                    </Pressable>
                  )}
                >
                  <BentoCard padding={CARD_PAD} onPress={() => openEdit(srv)}>
                    <View style={styles.cardTop}>
                      <View style={[styles.srvIcon, { backgroundColor: palette.purpleSoft }]}>
                        <AppIcon name="extension" size={20} color={palette.purple} />
                      </View>
                      <View style={styles.srvMeta}>
                        <View style={styles.nameLine}>
                          <Text
                            numberOfLines={1}
                            style={[styles.srvName, { color: palette.text }]}
                          >
                            {srv.name}
                          </Text>
                          {srv.hasAuth ? (
                            <View
                              style={[styles.authTag, { backgroundColor: palette.successSoft }]}
                            >
                              <AppIcon name="lock" size={11} color={palette.success} />
                              <Text style={[styles.authTagText, { color: palette.success }]}>
                                {t('mcp.authorized')}
                              </Text>
                            </View>
                          ) : null}
                        </View>
                        <Text
                          numberOfLines={1}
                          style={[styles.srvUrl, { color: palette.textSecondary }]}
                        >
                          {srv.endpointOrCmd}
                        </Text>
                      </View>
                      <Switch
                        value={srv.enabled}
                        onValueChange={(val) => void handleToggleEnabled(srv, val)}
                        trackColor={{ false: palette.fillSubtle, true: palette.success }}
                        thumbColor="#FFFFFF"
                      />
                    </View>

                    {discovered.length > 0 ? (
                      <View style={styles.toolsWrap}>
                        {discovered.slice(0, 6).map((t) => (
                          <View
                            key={t}
                            style={[styles.toolChip, { backgroundColor: palette.fillSecondary }]}
                          >
                            <Text style={[styles.toolChipText, { color: palette.textSecondary }]}>
                              {t}
                            </Text>
                          </View>
                        ))}
                      </View>
                    ) : null}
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
            {editing ? t('mcp.edit') : t('mcp.add')}
          </Text>

          <GlassInput
            label={t('common.name')}
            placeholder={t('mcp.nameHint')}
            value={name}
            onChangeText={setName}
          />

          <GlassInput
            label={t('mcp.url')}
            placeholder="https://example.com/mcp"
            autoCapitalize="none"
            autoCorrect={false}
            keyboardType="url"
            value={endpoint}
            onChangeText={setEndpoint}
          />

          <GlassInput
            label={t('mcp.token')}
            placeholder={editing?.hasAuth ? t('mcp.keepSecret') : t('mcp.secretHint')}
            secureTextEntry
            autoCapitalize="none"
            value={bearerToken}
            onChangeText={setBearerToken}
          />

          <View style={styles.customHeaderRow}>
            <View style={styles.flexOne}>
              <GlassInput
                label={t('mcp.header')}
                placeholder={t('mcp.headerHint')}
                autoCapitalize="none"
                value={customHeaderKey}
                onChangeText={setCustomHeaderKey}
              />
            </View>
            <View style={styles.flexOne}>
              <GlassInput
                label={t('mcp.headerValue')}
                placeholder={t('common.optional')}
                secureTextEntry
                autoCapitalize="none"
                value={customHeaderVal}
                onChangeText={setCustomHeaderVal}
              />
            </View>
          </View>

          {formError ? (
            <Text style={[styles.errorText, { color: palette.danger }]}>{formError}</Text>
          ) : null}

          <JellyPressable onPress={() => void handleSave()} disabled={saving} haptic="medium">
            <View style={[styles.saveBtn, { backgroundColor: palette.accentFill }]}>
              <Text style={styles.saveBtnText}>{saving ? t('common.saving') : t('common.save')}</Text>
            </View>
          </JellyPressable>
        </ScrollView>
      </GlassModal>

      <GlassConfirmModal
        visible={deleteTarget !== null}
        title={deleteTarget ? t('common.deleteNamed', { name: deleteTarget.name }) : t('mcp.delete')}
        message={t('mcp.deleteMessage')}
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
    width: 44,
    height: 44,
    alignItems: 'center',
    justifyContent: 'center',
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
  centerPad: {
    paddingVertical: 64,
    alignItems: 'center',
  },
  emptyBox: {
    alignItems: 'center',
    gap: 14,
    paddingTop: 72,
  },
  emptyIcon: {
    width: 60,
    height: 60,
    borderRadius: 30,
    alignItems: 'center',
    justifyContent: 'center',
  },
  emptyTitle: {
    fontSize: 16,
    fontWeight: '600',
  },
  emptyBtn: {
    height: 44,
    paddingHorizontal: 22,
    borderRadius: Radii.control,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: 4,
  },
  emptyBtnText: {
    color: '#FFFFFF',
    fontSize: 14,
    fontWeight: '600',
  },
  cardTop: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
  },
  srvIcon: {
    width: 42,
    height: 42,
    borderRadius: SRV_ICON_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  srvMeta: {
    flex: 1,
    gap: 3,
  },
  nameLine: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
  },
  srvName: {
    fontSize: 16,
    fontWeight: '700',
    flexShrink: 1,
  },
  authTag: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 3,
    paddingHorizontal: 7,
    paddingVertical: 2,
    borderRadius: concentric(Radii.card, 14),
  },
  authTagText: {
    fontSize: 10.5,
    fontWeight: '700',
  },
  srvUrl: {
    fontSize: 12.5,
  },
  toolsWrap: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 6,
    marginTop: 12,
  },
  toolChip: {
    paddingHorizontal: 8,
    paddingVertical: 4,
    borderRadius: concentric(Radii.card, 14),
  },
  toolChipText: {
    fontSize: 11.5,
    fontWeight: '500',
  },
  swipeContainer: {
    borderRadius: Radii.card,
    overflow: 'hidden',
  },
  swipeDeleteBtn: {
    width: 76,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 4,
  },
  swipeDeleteText: {
    color: '#FFFFFF',
    fontSize: 12,
    fontWeight: '600',
  },
  modalScroll: {
    maxHeight: 540,
  },
  modalStack: {
    gap: 12,
  },
  modalTitle: {
    fontSize: 18,
    fontWeight: '700',
    textAlign: 'center',
  },
  customHeaderRow: {
    flexDirection: 'row',
    gap: 10,
  },
  flexOne: { flex: 1 },
  errorText: {
    fontSize: 13,
    textAlign: 'center',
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
    fontWeight: '700',
  },
});
