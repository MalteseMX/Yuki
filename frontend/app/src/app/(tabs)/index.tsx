import { useRouter } from 'expo-router';
import { useEffect, useMemo, useState } from 'react';
import {
  FlatList,
  Pressable,
  RefreshControl,
  ScrollView,
  StyleSheet,
  useWindowDimensions,
  View,
} from 'react-native';
import ReanimatedSwipeable from 'react-native-gesture-handler/ReanimatedSwipeable';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { DOCK_RESERVED_HEIGHT } from '@/components/glass/floating-island-dock';
import { GlassConfirmModal, GlassModal } from '@/components/glass/glass-modal';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text, AppTextInput } from '@/components/ui/app-text';
import { AvatarBadge } from '@/components/ui/avatar-badge';
import { showAppToast } from '@/components/glass/toast-host';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import {
  formatAssistantLiveStatus,
  formatMessagePreview,
  formatRelativeTime,
} from '@/lib/formatters/chat';
import { hapticToggle } from '@/lib/haptics';
import type { Assistant } from '@/lib/types/api';
import type { MessageSearchHit } from '@/lib/storage/chat-db';
import {
  useChatActions,
  useChatAssistants,
  useChatDrafts,
  useChatTimeline,
} from '@/stores/chat-store';
import { useAppTheme } from '@/theme/theme-provider';
import { Radii, Typography, YUKI_LAYOUT } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

export default function ChatsScreen() {
  const { t, locale } = useAppTranslation();
  const { palette } = useAppTheme();
  const insets = useSafeAreaInsets();
  const { width } = useWindowDimensions();
  const isRegular = width >= YUKI_LAYOUT.splitBreakpointPx;
  const router = useRouter();
  const { assistants, bootstrapping, wsState } = useChatAssistants();
  const { activeRuns } = useChatTimeline();
  const { draftsByAssistant } = useChatDrafts();
  const {
    refreshBootstrap,
    searchMessages,
    upsertAssistantLocal,
    removeAssistantLocal,
  } = useChatActions();

  const [query, setQuery] = useState('');
  const [messageHits, setMessageHits] = useState<MessageSearchHit[]>([]);
  const [menuTarget, setMenuTarget] = useState<Assistant | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<Assistant | null>(null);
  const [deleting, setDeleting] = useState(false);

  const trimmedQuery = query.trim();

  useEffect(() => {
    if (!trimmedQuery) return;
    let active = true;
    const timer = setTimeout(() => {
      searchMessages(trimmedQuery, undefined, 40)
        .then((hits) => {
          if (active) setMessageHits(hits);
        })
        .catch(() => {
          if (active) setMessageHits([]);
        });
    }, 180);
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [trimmedQuery, searchMessages]);

  const displayedMessageHits = trimmedQuery ? messageHits : [];
  const assistantById = useMemo(
    () => new Map(assistants.map((a) => [a.id, a])),
    [assistants],
  );

  const visibleList = useMemo(() => {
    const q = query.trim().toLowerCase();
    return assistants.filter((a) => {
      if (a.archived) return false;
      if (!q) return true;
      const draftText = draftsByAssistant[a.id]?.text ?? '';
      return (
        a.name.toLowerCase().includes(q) ||
        a.bio.toLowerCase().includes(q) ||
        draftText.toLowerCase().includes(q) ||
        formatMessagePreview(a.lastMessage, t).toLowerCase().includes(q)
      );
    });
  }, [assistants, draftsByAssistant, query, t]);

  const pinnedList = useMemo(
    () => visibleList.filter((a) => a.pinned),
    [visibleList],
  );

  const handleTogglePin = async (assistant: Assistant) => {
    setMenuTarget(null);
    const nextPinned = !assistant.pinned;
    hapticToggle(nextPinned);
    upsertAssistantLocal({ ...assistant, pinned: nextPinned });
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, { pinned: nextPinned });
      upsertAssistantLocal(updated);
    } catch {
      upsertAssistantLocal(assistant);
    }
  };

  const handleConfirmDelete = async () => {
    if (!deleteTarget) return;
    setDeleting(true);
    try {
      await yukiApi.deleteAssistant(deleteTarget.id);
      removeAssistantLocal(deleteTarget.id);
      setDeleteTarget(null);
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.deleteFailed'), 'error');
    } finally {
      setDeleting(false);
    }
  };

  const renderRow = ({ item, index }: { item: Assistant; index: number }) => {
    const liveText = formatAssistantLiveStatus(item.status, activeRuns[item.id]?.toolName, t);
    const draft = draftsByAssistant[item.id];
    const hasDraft = Boolean(draft && (draft.text.trim().length > 0 || draft.attachments.length > 0));
    const draftSummary = draft
      ? draft.text.trim() ||
        (draft.attachments.some((att) => att.type === 'image')
          ? t('chat.imagePreview')
          : t('chat.filePreview'))
      : '';
    const preview = liveText || formatMessagePreview(item.lastMessage, t);
    const timeText = formatRelativeTime(
      (hasDraft ? draft?.updatedAt : undefined) ?? item.lastMessageAt ?? item.updatedAt,
      t,
      locale,
    );
    const isBusy = Boolean(liveText);
    const isFirst = index === 0;
    const isLast = index === visibleList.length - 1;

    return (
      <View
        style={[
          styles.groupedItemWrap,
          { backgroundColor: palette.cardSurface },
          isFirst ? styles.groupedFirst : null,
          isLast ? styles.groupedLast : null,
        ]}
      >
        <ReanimatedSwipeable
          friction={2}
          overshootLeft={false}
          overshootRight={false}
          renderLeftActions={(_progress, _translation, swipeable) => (
            <Pressable
              onPress={() => {
                swipeable.close();
                void handleTogglePin(item);
              }}
              style={[styles.swipeBtn, { backgroundColor: palette.accentFill }]}
            >
              <AppIcon name={item.pinned ? 'pin-filled' : 'pin'} size={19} color="#FFFFFF" />
              <Text style={styles.swipeBtnText}>{item.pinned ? t('chats.unpin') : t('chats.pin')}</Text>
            </Pressable>
          )}
          renderRightActions={(_progress, _translation, swipeable) => (
            <View style={styles.swipeRightGroup}>
              <Pressable
                onPress={() => {
                  swipeable.close();
                  router.push({
                    pathname: '/assistant/[id]/schedules',
                    params: { id: item.id },
                  });
                }}
                style={[styles.swipeBtn, { backgroundColor: palette.warningFill }]}
              >
                <AppIcon name="clock" size={19} color="#FFFFFF" />
                <Text style={styles.swipeBtnText}>{t('tabs.schedules')}</Text>
              </Pressable>
              <Pressable
                onPress={() => {
                  swipeable.close();
                  setDeleteTarget(item);
                }}
                style={[styles.swipeBtn, { backgroundColor: palette.dangerFill }]}
              >
                <AppIcon name="trash" size={19} color="#FFFFFF" />
                <Text style={styles.swipeBtnText}>{t('common.delete')}</Text>
              </Pressable>
            </View>
          )}
        >
          <View style={{ backgroundColor: palette.cardSurface }}>
            <JellyPressable
              onPress={() => router.push({ pathname: '/chat/[id]', params: { id: item.id } })}
              onLongPress={() => setMenuTarget(item)}
            >
              <View style={styles.chatRow}>
                <AvatarBadge
                  name={item.name}
                  seed={item.id}
                  assetId={item.avatarAssetId}
                  size={50}
                  online={isBusy}
                  dotColor={palette.accent}
                />

                <View style={styles.chatMeta}>
                  <View style={styles.chatTopLine}>
                    <View style={styles.nameRow}>
                      {item.pinned ? (
                        <AppIcon name="pin-filled" size={13} color={palette.accent} />
                      ) : null}
                      <Text numberOfLines={1} style={[styles.chatName, { color: palette.text }]}>
                        {item.name}
                      </Text>
                    </View>
                    <Text style={[styles.chatTime, { color: palette.textTertiary }]}>
                      {timeText}
                    </Text>
                  </View>

                  <View style={styles.chatBottomLine}>
                    <Text
                      numberOfLines={1}
                      style={[
                        styles.chatPreview,
                        { color: isBusy ? palette.accent : palette.textSecondary },
                      ]}
                    >
                      {!isBusy && hasDraft ? (
                        <>
                          <Text style={{ color: palette.danger, fontWeight: '600' }}>
                            {t('chats.draftPrefix')}{' '}
                          </Text>
                          {draftSummary}
                        </>
                      ) : (
                        preview
                      )}
                    </Text>
                    {item.unreadCount > 0 ? (
                      <View style={[styles.unreadPill, { backgroundColor: palette.accentFill }]}>
                        <Text maxFontSizeMultiplier={1.2} style={styles.unreadText}>
                          {item.unreadCount > 99 ? '99+' : item.unreadCount}
                        </Text>
                      </View>
                    ) : null}
                  </View>
                </View>
              </View>
            </JellyPressable>
          </View>
        </ReanimatedSwipeable>
      </View>
    );
  };

  const listHeader = (
    <View style={styles.headerContainer}>
      <View style={styles.topRow}>
        <View style={styles.titleCluster}>
          <Text style={[styles.screenTitle, { color: palette.text }]}>{t('tabs.messages')}</Text>
          {wsState === 'reconnecting' ? (
            <View style={[styles.statusChip, { backgroundColor: palette.warningSoft }]}>
              <Text style={[styles.statusChipText, { color: palette.warning }]}>{t('chats.reconnecting')}</Text>
            </View>
          ) : null}
        </View>

        <JellyPressable
          compact
          accessibilityLabel={t('assistant.new')}
          onPress={() => router.push('/assistant/new')}
        >
          <View style={[styles.addBtn, { backgroundColor: palette.cardSurface }]}>
            <AppIcon name="plus" size={20} color={palette.accent} />
          </View>
        </JellyPressable>
      </View>

      <View style={[styles.searchBox, { backgroundColor: palette.fillSubtle }]}>
        <AppIcon name="search" size={17} color={palette.textTertiary} />
        <AppTextInput
          accessibilityLabel={t('chats.search')}
          placeholder={t('chats.search')}
          placeholderTextColor={palette.textTertiary}
          textAlignVertical="center"
          value={query}
          onChangeText={setQuery}
          style={[styles.searchInput, { color: palette.text }]}
        />
        {query ? (
          <JellyPressable compact accessibilityLabel={t('common.close')} onPress={() => setQuery('')}>
            <AppIcon name="close" size={16} color={palette.textTertiary} />
          </JellyPressable>
        ) : null}
      </View>

      {pinnedList.length > 0 ? (
        <ScrollView
          horizontal
          showsHorizontalScrollIndicator={false}
          contentContainerStyle={styles.pinnedStrip}
        >
          {pinnedList.map((item) => {
            const busy = Boolean(
              formatAssistantLiveStatus(item.status, activeRuns[item.id]?.toolName, t),
            );
            return (
              <JellyPressable
                key={item.id}
                onPress={() => router.push({ pathname: '/chat/[id]', params: { id: item.id } })}
                onLongPress={() => setMenuTarget(item)}
              >
                <View style={styles.pinnedItem}>
                  <View style={styles.pinnedAvatarWrap}>
                    <AvatarBadge
                      name={item.name}
                      seed={item.id}
                      assetId={item.avatarAssetId}
                      size={52}
                      online={busy}
                      dotColor={palette.accent}
                    />
                    {item.unreadCount > 0 ? (
                      <View style={[styles.pinnedBadge, { backgroundColor: palette.dangerFill }]}>
                        <Text style={styles.pinnedBadgeText}>
                          {item.unreadCount > 9 ? '9+' : item.unreadCount}
                        </Text>
                      </View>
                    ) : null}
                  </View>
                  <Text
                    numberOfLines={1}
                    style={[styles.pinnedName, { color: palette.text }]}
                  >
                    {item.name}
                  </Text>
                </View>
              </JellyPressable>
            );
          })}
        </ScrollView>
      ) : null}
    </View>
  );

  return (
    <View style={styles.container}>
      <FlatList
        data={visibleList}
        keyExtractor={(item) => item.id}
        renderItem={renderRow}
        ListHeaderComponent={listHeader}
        ListFooterComponent={
          displayedMessageHits.length > 0 ? (
            <View style={styles.historySection}>
              <Text style={[styles.historyHeader, { color: palette.textSecondary }]}>
                {t('chats.searchHistoryTitle', { count: displayedMessageHits.length })}
              </Text>
              <View style={[styles.historyCard, { backgroundColor: palette.cardSurface }]}>
                {displayedMessageHits.map((hit) => {
                  const target = assistantById.get(hit.assistantId);
                  if (!target) return null;
                  return (
                    <JellyPressable
                      key={`${hit.assistantId}:${hit.seq}`}
                      onPress={() =>
                        router.push({
                          pathname: '/chat/[id]',
                          params: { id: hit.assistantId, jumpSeq: String(hit.seq) },
                        })
                      }
                    >
                      <View style={styles.chatRow}>
                        <AvatarBadge
                          name={target.name}
                          seed={target.id}
                          assetId={target.avatarAssetId}
                          size={44}
                        />
                        <View style={styles.chatMeta}>
                          <View style={styles.chatTopLine}>
                            <Text numberOfLines={1} style={[styles.chatName, { color: palette.text }]}>
                              {target.name}
                            </Text>
                            <Text style={[styles.chatTime, { color: palette.textTertiary }]}>
                              {formatRelativeTime(hit.message.createdAt, t, locale)}
                            </Text>
                          </View>
                          <Text
                            numberOfLines={2}
                            style={[styles.chatPreview, { color: palette.textSecondary }]}
                          >
                            {hit.snippet}
                          </Text>
                        </View>
                      </View>
                    </JellyPressable>
                  );
                })}
              </View>
            </View>
          ) : undefined
        }
        contentContainerStyle={{
          paddingTop: isRegular ? 12 : insets.top + 12,
          paddingHorizontal: 16,
          paddingBottom: isRegular
            ? Math.max(insets.bottom, 16) + 12
            : insets.bottom + DOCK_RESERVED_HEIGHT + 24,
          flexGrow: 1,
        }}
        refreshControl={
          <RefreshControl
            refreshing={bootstrapping}
            onRefresh={() => void refreshBootstrap()}
            tintColor={palette.accent}
          />
        }
        ListEmptyComponent={
          !bootstrapping && displayedMessageHits.length === 0 ? (
            <View style={styles.emptyContent}>
              <View style={[styles.emptyIconCircle, { backgroundColor: palette.accentSoft }]}>
                <AppIcon name="chat-filled" size={28} color={palette.accent} />
              </View>
              <Text style={[styles.emptyTitle, { color: palette.text }]}>
                {query ? t('chats.noMatches') : t('chats.empty')}
              </Text>
              {!query ? (
                <JellyPressable onPress={() => router.push('/assistant/new')}>
                  <View style={[styles.emptyPrimaryBtn, { backgroundColor: palette.accentFill }]}>
                    <Text style={styles.emptyPrimaryText}>{t('chats.createFirst')}</Text>
                  </View>
                </JellyPressable>
              ) : null}
            </View>
          ) : undefined
        }
      />

      <GlassModal
        visible={menuTarget !== null}
        onClose={() => setMenuTarget(null)}
        position="bottom"
      >
        {menuTarget ? (
          <View style={styles.sheetList}>
            <Text style={[styles.sheetTitle, { color: palette.text }]}>{menuTarget.name}</Text>

            <JellyPressable onPress={() => void handleTogglePin(menuTarget)}>
              <View style={styles.sheetRow}>
                <AppIcon
                  name={menuTarget.pinned ? 'pin-filled' : 'pin'}
                  size={19}
                  color={palette.accent}
                />
                <Text style={[styles.sheetRowText, { color: palette.text }]}>
                  {menuTarget.pinned ? t('chats.unpin') : t('chats.pinChat')}
                </Text>
              </View>
            </JellyPressable>

            <JellyPressable
              onPress={() => {
                const id = menuTarget.id;
                setMenuTarget(null);
                router.push({ pathname: '/assistant/[id]/schedules', params: { id } });
              }}
            >
              <View style={styles.sheetRow}>
                <AppIcon name="clock" size={19} color={palette.warning} />
                <Text style={[styles.sheetRowText, { color: palette.text }]}>{t('schedule.title')}</Text>
              </View>
            </JellyPressable>

            <JellyPressable
              onPress={() => {
                const id = menuTarget.id;
                setMenuTarget(null);
                router.push({ pathname: '/assistant/[id]', params: { id } });
              }}
            >
              <View style={styles.sheetRow}>
                <AppIcon name="person" size={19} color={palette.text} />
                <Text style={[styles.sheetRowText, { color: palette.text }]}>{t('assistant.details')}</Text>
              </View>
            </JellyPressable>

            <JellyPressable
              onPress={() => {
                const target = menuTarget;
                setMenuTarget(null);
                setDeleteTarget(target);
              }}
            >
              <View style={styles.sheetRow}>
                <AppIcon name="trash" size={19} color={palette.danger} />
                <Text style={[styles.sheetRowText, { color: palette.danger }]}>{t('assistant.delete')}</Text>
              </View>
            </JellyPressable>
          </View>
        ) : null}
      </GlassModal>

      <GlassConfirmModal
        visible={deleteTarget !== null}
        title={deleteTarget ? t('common.deleteNamed', { name: deleteTarget.name }) : t('assistant.delete')}
        message={t('assistant.deleteMessage')}
        confirmText={t('common.delete')}
        loading={deleting}
        onConfirm={() => void handleConfirmDelete()}
        onCancel={() => setDeleteTarget(null)}
      />
    </View>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1 },
  headerContainer: {
    marginBottom: 14,
    gap: 12,
  },
  topRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  titleCluster: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
  },
  screenTitle: {
    fontSize: 30,
    fontWeight: '700',
    letterSpacing: -0.5,
  },
  statusChip: {
    paddingHorizontal: 10,
    paddingVertical: 4,
    borderRadius: Radii.pill,
  },
  statusChipText: {
    fontSize: 12,
    fontWeight: '600',
  },
  addBtn: {
    width: 44,
    height: 44,
    borderRadius: 22,
    alignItems: 'center',
    justifyContent: 'center',
  },
  searchBox: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingHorizontal: 12,
    minHeight: 40,
    paddingVertical: 6,
    borderRadius: Radii.control,
  },
  searchInput: {
    flex: 1,
    minHeight: 28,
    fontSize: 15,
    paddingVertical: 0,
    paddingHorizontal: 0,
  },
  pinnedStrip: {
    gap: 14,
    paddingVertical: 4,
    paddingHorizontal: 2,
  },
  pinnedItem: {
    width: 64,
    alignItems: 'center',
    gap: 6,
  },
  pinnedAvatarWrap: {
    position: 'relative',
  },
  pinnedBadge: {
    position: 'absolute',
    top: -3,
    right: -4,
    minWidth: 18,
    height: 18,
    borderRadius: 9,
    paddingHorizontal: 4,
    alignItems: 'center',
    justifyContent: 'center',
  },
  pinnedBadgeText: {
    color: '#FFFFFF',
    fontSize: 10,
    fontWeight: '700',
    ...Typography.tabular,
  },
  pinnedName: {
    fontSize: 12,
    fontWeight: '500',
  },
  groupedItemWrap: {
    overflow: 'hidden',
  },
  groupedFirst: {
    borderTopLeftRadius: Radii.card,
    borderTopRightRadius: Radii.card,
  },
  groupedLast: {
    borderBottomLeftRadius: Radii.card,
    borderBottomRightRadius: Radii.card,
  },
  swipeRightGroup: {
    flexDirection: 'row',
  },
  swipeBtn: {
    width: 74,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 4,
  },
  swipeBtnText: {
    color: '#FFFFFF',
    fontSize: 11.5,
    fontWeight: '600',
  },
  chatRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingHorizontal: 14,
    paddingVertical: 12,
  },
  chatMeta: {
    flex: 1,
    gap: 4,
  },
  chatTopLine: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 8,
  },
  nameRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 4,
    flex: 1,
  },
  chatName: {
    fontSize: 16,
    fontWeight: '600',
    flexShrink: 1,
  },
  chatTime: {
    fontSize: 12,
    ...Typography.tabular,
  },
  chatBottomLine: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 8,
  },
  chatPreview: {
    flex: 1,
    fontSize: 14,
  },
  unreadPill: {
    minWidth: 22,
    height: 22,
    borderRadius: 11,
    paddingHorizontal: 6,
    alignItems: 'center',
    justifyContent: 'center',
  },
  unreadText: {
    color: '#FFFFFF',
    fontSize: 12,
    fontWeight: '700',
    ...Typography.tabular,
  },
  emptyContent: {
    alignItems: 'center',
    gap: 14,
    paddingTop: 72,
  },
  emptyIconCircle: {
    width: 60,
    height: 60,
    borderRadius: 30,
    alignItems: 'center',
    justifyContent: 'center',
  },
  emptyTitle: {
    fontSize: 17,
    fontWeight: '600',
  },
  emptyPrimaryBtn: {
    height: 44,
    paddingHorizontal: 24,
    borderRadius: Radii.control,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: 4,
  },
  emptyPrimaryText: {
    color: '#FFFFFF',
    fontSize: 14.5,
    fontWeight: '600',
  },
  sheetList: {
    paddingTop: 2,
    gap: 2,
  },
  sheetTitle: {
    fontSize: 16,
    fontWeight: '700',
    textAlign: 'center',
    paddingBottom: 10,
  },
  sheetRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingHorizontal: 4,
    height: 48,
  },
  sheetRowText: {
    fontSize: 15.5,
    fontWeight: '500',
  },
  historySection: {
    marginTop: 18,
    gap: 8,
  },
  historyHeader: {
    fontSize: 13,
    fontWeight: '600',
    marginLeft: 12,
  },
  historyCard: {
    borderRadius: Radii.card,
    overflow: 'hidden',
  },
});
