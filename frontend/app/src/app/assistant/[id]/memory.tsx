import { useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useEffect, useState } from 'react';
import {
  ActivityIndicator,
  Pressable,
  RefreshControl,
  ScrollView,
  StyleSheet,
  View,
} from 'react-native';
import ReanimatedSwipeable from 'react-native-gesture-handler/ReanimatedSwipeable';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { BentoCard } from '@/components/glass/bento-card';
import { GlassConfirmModal } from '@/components/glass/glass-modal';
import { GlassStage } from '@/components/glass/glass-stage';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { showAppToast } from '@/components/glass/toast-host';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import type { CoreMemoryEntry, CoreMemorySection } from '@/lib/types/api';
import { useAppTheme } from '@/theme/theme-provider';
import { Radii } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

export default function AssistantMemoryScreen() {
  const { t } = useAppTranslation();
  const { id } = useLocalSearchParams<{ id: string }>();
  const assistantId = Array.isArray(id) ? id[0] : id;
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { palette } = useAppTheme();

  const [sections, setSections] = useState<CoreMemorySection[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<CoreMemoryEntry | null>(null);
  const [deleting, setDeleting] = useState(false);

  const loadMemory = useCallback(
    async (isRefresh = false) => {
      if (!assistantId) return;
      if (isRefresh) setRefreshing(true);
      try {
        const tree = await yukiApi.getCoreMemory(assistantId);
        setSections((tree.sections ?? []).filter((s) => (s.entries?.length ?? 0) > 0));
        setLoadFailed(false);
      } catch (err) {
        setLoadFailed(true);
        showAppToast(err instanceof ApiError ? err.message : t('error.requestFailed'), 'error');
      } finally {
        setLoading(false);
        setRefreshing(false);
      }
    },
    [assistantId, t],
  );

  useEffect(() => {
    if (!assistantId) return;
    let active = true;
    yukiApi
      .getCoreMemory(assistantId)
      .then((tree) => {
        if (active) {
          setSections((tree.sections ?? []).filter((s) => (s.entries?.length ?? 0) > 0));
          setLoadFailed(false);
        }
      })
      .catch(() => {
        if (active) setLoadFailed(true);
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [assistantId]);

  const handleConfirmDelete = async () => {
    if (!assistantId || !deleteTarget) return;
    setDeleting(true);
    try {
      await yukiApi.deleteCoreMemoryEntry(assistantId, deleteTarget.id);
      setDeleteTarget(null);
      await loadMemory();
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
        <Text style={[styles.titlePillText, { color: palette.text }]}>{t('assistant.memory')}</Text>
      </LiquidGlassSurface>

      <View style={styles.navPlaceholder} />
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
            onRefresh={() => void loadMemory(true)}
            tintColor={palette.accent}
          />
        }
      >
        {loading ? (
          <View style={styles.centerPad}>
            <ActivityIndicator size="small" color={palette.accent} />
          </View>
        ) : loadFailed && sections.length === 0 ? (
          <View style={styles.emptyBox}>
            <View style={[styles.emptyIcon, { backgroundColor: palette.dangerSoft }]}>
              <AppIcon name="refresh" size={24} color={palette.danger} />
            </View>
            <Text style={[styles.emptyTitle, { color: palette.text }]}>{t('error.requestFailed')}</Text>
            <JellyPressable onPress={() => { setLoading(true); void loadMemory(false); }}>
              <View style={[styles.retryBtn, { backgroundColor: palette.accentFill }]}>
                <Text style={styles.retryBtnText}>{t('error.reload')}</Text>
              </View>
            </JellyPressable>
          </View>
        ) : sections.length === 0 ? (
          <View style={styles.emptyBox}>
            <View style={[styles.emptyIcon, { backgroundColor: palette.successSoft }]}>
              <AppIcon name="brain" size={26} color={palette.success} />
            </View>
            <Text style={[styles.emptyTitle, { color: palette.text }]}>{t('memory.empty')}</Text>
          </View>
        ) : (
          sections.map((sec) => (
            <View key={sec.id} style={styles.sectionGroup}>
              <Text style={[styles.secTitle, { color: palette.textSecondary }]}>{sec.title}</Text>
              <BentoCard padding={0} radius={Radii.card} contentStyle={styles.memoryListInner}>
                {(sec.entries ?? []).map((entry) => (
                  <View key={entry.id}>
                    <ReanimatedSwipeable
                      friction={2}
                      overshootRight={false}
                      renderRightActions={(_progress, _translation, swipeable) => (
                        <Pressable
                          onPress={() => {
                            swipeable.close();
                            setDeleteTarget(entry);
                          }}
                          style={[styles.swipeDelete, { backgroundColor: palette.dangerFill }]}
                        >
                          <AppIcon name="trash" size={17} color="#FFFFFF" />
                          <Text style={styles.swipeDeleteText}>{t('memory.remove')}</Text>
                        </Pressable>
                      )}
                    >
                      <View style={[styles.entryRow, { backgroundColor: palette.cardSurface }]}>
                        <Text style={[styles.entryText, { color: palette.text }]}>
                          {entry.content}
                        </Text>
                        <JellyPressable
                          compact
                          accessibilityLabel={t('memory.remove')}
                          onPress={() => setDeleteTarget(entry)}
                        >
                          <AppIcon name="trash" size={16} color={palette.textTertiary} />
                        </JellyPressable>
                      </View>
                    </ReanimatedSwipeable>
                  </View>
                ))}
              </BentoCard>
            </View>
          ))
        )}
      </ScrollView>

      <GlassConfirmModal
        visible={deleteTarget !== null}
        title={t('memory.forget')}
        message={t('memory.forgetMessage')}
        confirmText={t('memory.remove')}
        loading={deleting}
        onConfirm={() => void handleConfirmDelete()}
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
  navPlaceholder: { width: 44 },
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
    gap: 12,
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
  sectionGroup: {
    gap: 8,
  },
  secTitle: {
    fontSize: 13,
    fontWeight: '600',
    marginLeft: 12,
  },
  memoryListInner: {
    paddingVertical: 4,
  },
  entryRow: {
    flexDirection: 'row',
    alignItems: 'flex-start',
    justifyContent: 'space-between',
    gap: 12,
    paddingHorizontal: 16,
    paddingVertical: 13,
  },
  swipeDelete: {
    width: 72,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 3,
  },
  swipeDeleteText: {
    color: '#FFFFFF',
    fontSize: 11.5,
    fontWeight: '600',
  },
  entryText: {
    flex: 1,
    fontSize: 14.5,
    lineHeight: 21,
  },
  retryBtn: {
    marginTop: 8,
    paddingHorizontal: 20,
    height: 40,
    borderRadius: Radii.control,
    alignItems: 'center',
    justifyContent: 'center',
  },
  retryBtnText: {
    color: '#FFFFFF',
    fontSize: 14,
    fontWeight: '600',
  },
});
