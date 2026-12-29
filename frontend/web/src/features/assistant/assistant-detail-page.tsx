import { ApiError, concentric, Radii, type McpServer } from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import {
  GlassConfirmModal,
  GlassModal,
  MODAL_INNER_RADIUS,
} from '@/components/glass/glass-modal.tsx';
import {
  BentoCard,
  FloatingNavCircle,
  FloatingTopBar,
} from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { AppleSwitch } from '@/components/ui/glass-input.tsx';
import { useChatActions, useChatAssistants } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const CARD_PAD = 14;
const TILE_ICON_RADIUS = concentric(Radii.card, CARD_PAD);

/**
 * 1:1 Web mirror of frontend/app/src/app/assistant/[id]/index.tsx:
 * Centered 82px hero avatar, 3 equal quick-action Bento tiles,
 * 3 rows of 2-column Bento square tiles (Schedules, MCP, Web Search, Memory, Webhooks, Browser),
 * MCP binding sheet, and delete BentoCard.
 */
export function AssistantDetailPage() {
  const { t } = useAppTranslation();
  const { id: assistantId } = useParams<{ id: string }>();
  const navigate = useNavigate();
  const { assistants } = useChatAssistants();
  const { upsertAssistantLocal, removeAssistantLocal } = useChatActions();

  const [scheduleCount, setScheduleCount] = useState(0);
  const [webhookCount, setWebhookCount] = useState(0);
  const [mcpServers, setMcpServers] = useState<McpServer[]>([]);
  const [mcpSheetOpen, setMcpSheetOpen] = useState(false);
  const [savingMcp, setSavingMcp] = useState(false);
  const [deleteOpen, setDeleteOpen] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [loadFailed, setLoadFailed] = useState(false);
  const [reloadTick, setReloadTick] = useState(0);

  const assistant = assistants.find((a) => a.id === assistantId);

  useEffect(() => {
    if (!assistantId) return;
    let active = true;
    void reloadTick;

    Promise.all([
      yukiApi.getAssistant(assistantId).catch(() => null),
      yukiApi.listSchedules(assistantId).catch(() => ({ items: [] })),
      yukiApi.listWebhooks(assistantId).catch(() => ({ items: [] })),
      yukiApi.listMcpServers().catch(() => ({ items: [] })),
    ]).then(([asst, schedRes, webhookRes, mcpRes]) => {
      if (!active) return;
      if (asst) {
        setLoadFailed(false);
        upsertAssistantLocal(asst);
      } else {
        setLoadFailed(true);
      }
      setScheduleCount((schedRes.items ?? []).filter((s) => s.enabled).length);
      setWebhookCount(
        (webhookRes.items ?? []).filter((w) => w.enabled && !w.disabledByAdmin).length,
      );
      setMcpServers(mcpRes.items ?? []);
    });

    return () => {
      active = false;
    };
  }, [assistantId, reloadTick, upsertAssistantLocal]);

  const handleTogglePin = async () => {
    if (!assistant) return;
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, { pinned: !assistant.pinned });
      upsertAssistantLocal(updated);
    } catch {
      // ignore
    }
  };

  const handleToggleWebSearch = async (next: boolean) => {
    if (!assistant) return;
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, {
        toolConfig: { ...assistant.toolConfig, tavilyEnabled: next },
      });
      upsertAssistantLocal(updated);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.saveFailed'));
    }
  };

  const handleToggleMcpBinding = async (serverId: string) => {
    if (!assistant || savingMcp) return;
    const current = assistant.toolConfig?.mcpIds ?? [];
    const nextIds = current.includes(serverId)
      ? current.filter((x) => x !== serverId)
      : [...current, serverId];
    setSavingMcp(true);
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, {
        toolConfig: { ...assistant.toolConfig, mcpIds: nextIds },
      });
      upsertAssistantLocal(updated);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.saveFailed'));
    } finally {
      setSavingMcp(false);
    }
  };

  const handleDelete = async () => {
    if (!assistant) return;
    setDeleting(true);
    try {
      await yukiApi.deleteAssistant(assistant.id);
      removeAssistantLocal(assistant.id);
      setDeleteOpen(false);
      navigate('/chats', { replace: true });
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.deleteFailed'));
    } finally {
      setDeleting(false);
    }
  };

  const boundMcpIds = assistant?.toolConfig?.mcpIds ?? [];
  const enabledMcpServers = mcpServers.filter((s) => s.enabled);

  return (
    <div className="relative flex h-full flex-col bg-[var(--canvas-base)]">
      <FloatingTopBar
        headingLevel="span"
        left={
          <FloatingNavCircle onClick={() => navigate(-1)} ariaLabel={t('common.back')} size={44}>
            <AppIcon name="back" size={20} color="var(--text-primary)" />
          </FloatingNavCircle>
        }
        center={t('assistant.details')}
        right={
          <FloatingNavCircle
            onClick={() => assistantId && navigate(`/assistant/${assistantId}/edit`)}
            ariaLabel={t('assistant.edit')}
            size={44}
          >
            <AppIcon name="edit" size={18} color="var(--accent)" />
          </FloatingNavCircle>
        }
      />

      {!assistant ? (
        <div className="flex flex-1 flex-col items-center justify-center gap-3 px-6">
          {loadFailed ? (
            <>
              <p className="text-[13px] text-[var(--text-secondary)]">
                {t('assistant.loadFailed')}
              </p>
              <button
                type="button"
                onClick={() => {
                  setLoadFailed(false);
                  setReloadTick((n) => n + 1);
                }}
                className="yuki-pressable h-[44px] border-0 px-5 text-[13px] font-semibold text-white"
                style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
              >
                {t('error.reload')}
              </button>
            </>
          ) : (
            <Loader2 className="size-6 animate-spin text-[var(--accent)]" />
          )}
        </div>
      ) : (
        <div className="yuki-scroll yuki-scroll-with-topbar min-h-0 flex-1 overflow-y-auto px-4 pt-[calc(72px+env(safe-area-inset-top,0px))] pb-9">
          <div className="mx-auto flex w-full max-w-[560px] flex-col gap-3.5">
            {/* Hero avatar + name + bio */}
            <div className="flex flex-col items-center gap-1.5 py-2 text-center">
              <AvatarBadge
                name={assistant.name}
                seed={assistant.id}
                assetId={assistant.avatarAssetId}
                size={82}
              />
              <h1 className="mt-1.5 text-[18px] font-bold tracking-[-0.3px] text-[var(--text-primary)]">
                {assistant.name}
              </h1>
              {assistant.bio ? (
                <p className="px-3 text-[13px] leading-[18px] text-[var(--text-secondary)]">
                  {assistant.bio}
                </p>
              ) : null}
            </div>

            {/* 3 Quick-action Bento tiles */}
            <div className="grid grid-cols-3 gap-2.5">
              <BentoCard
                padding={12}
                radius={Radii.card}
                contentClassName="flex h-[62px] flex-col items-center justify-center gap-1"
                onClick={() => navigate(`/chat/${assistant.id}`)}
              >
                <AppIcon name="chat-filled" size={20} color="var(--accent)" />
                <span className="text-[11.5px] font-semibold text-[var(--accent)]">
                  {t('assistant.send')}
                </span>
              </BentoCard>

              <BentoCard
                padding={12}
                radius={Radii.card}
                contentClassName="flex h-[62px] flex-col items-center justify-center gap-1"
                onClick={() => void handleTogglePin()}
              >
                <AppIcon
                  name={assistant.pinned ? 'pin-filled' : 'pin'}
                  size={20}
                  color={assistant.pinned ? 'var(--accent)' : 'var(--text-primary)'}
                />
                <span
                  className="text-[11.5px] font-semibold"
                  style={{
                    color: assistant.pinned ? 'var(--accent)' : 'var(--text-primary)',
                  }}
                >
                  {assistant.pinned ? t('chats.pinned') : t('chats.pin')}
                </span>
              </BentoCard>

              <BentoCard
                padding={12}
                radius={Radii.card}
                contentClassName="flex h-[62px] flex-col items-center justify-center gap-1"
                onClick={() => navigate(`/assistant/${assistant.id}/edit`)}
              >
                <AppIcon name="edit" size={20} color="var(--text-primary)" />
                <span className="text-[11.5px] font-semibold text-[var(--text-primary)]">
                  {t('assistant.settings')}
                </span>
              </BentoCard>
            </div>

            {/* Bento Grid Row 1: Schedules + MCP */}
            <div className="grid grid-cols-2 gap-3">
              <BentoCard
                padding={CARD_PAD}
                contentClassName="flex min-h-[128px] flex-col justify-between"
                onClick={() => navigate(`/assistant/${assistant.id}/schedules`)}
              >
                <div
                  className="flex size-[40px] items-center justify-center"
                  style={{
                    borderRadius: TILE_ICON_RADIUS,
                    backgroundColor: 'var(--warning-soft)',
                  }}
                >
                  <AppIcon name="clock" size={20} color="var(--warning)" />
                </div>
                <div>
                  <p className="tabular-nums text-[20px] leading-tight font-bold text-[var(--text-primary)]">
                    {scheduleCount}
                  </p>
                  <p className="mt-0.5 text-[12px] font-semibold text-[var(--text-secondary)]">
                    {t('schedule.title')}
                  </p>
                </div>
              </BentoCard>

              <BentoCard
                padding={CARD_PAD}
                contentClassName="flex min-h-[128px] flex-col justify-between"
                onClick={() => setMcpSheetOpen(true)}
              >
                <div
                  className="flex size-[40px] items-center justify-center"
                  style={{
                    borderRadius: TILE_ICON_RADIUS,
                    backgroundColor: 'var(--purple-soft)',
                  }}
                >
                  <AppIcon name="extension" size={20} color="var(--purple)" />
                </div>
                <div>
                  <p className="tabular-nums text-[20px] leading-tight font-bold text-[var(--text-primary)]">
                    {boundMcpIds.length}
                  </p>
                  <p className="mt-0.5 text-[12px] font-semibold text-[var(--text-secondary)]">
                    {t('mcp.extensions')}
                  </p>
                </div>
              </BentoCard>
            </div>

            {/* Bento Grid Row 2: Web Search + Memory */}
            <div className="grid grid-cols-2 gap-3">
              <BentoCard
                padding={CARD_PAD}
                contentClassName="flex min-h-[128px] flex-col justify-between"
              >
                <div className="flex items-center justify-between">
                  <div
                    className="flex size-[40px] items-center justify-center"
                    style={{
                      borderRadius: TILE_ICON_RADIUS,
                      backgroundColor: 'var(--accent-soft)',
                    }}
                  >
                    <AppIcon name="globe" size={20} color="var(--accent)" />
                  </div>
                  <AppleSwitch
                    checked={Boolean(assistant.toolConfig?.tavilyEnabled)}
                    onChange={(val) => void handleToggleWebSearch(val)}
                    ariaLabel={t('assistant.webSearch')}
                  />
                </div>
                <p className="text-[13.5px] font-bold text-[var(--text-primary)]">
                  {t('assistant.webSearch')}
                </p>
              </BentoCard>

              <BentoCard
                padding={CARD_PAD}
                contentClassName="flex min-h-[128px] flex-col justify-between"
                onClick={() => navigate(`/assistant/${assistant.id}/memory`)}
              >
                <div
                  className="flex size-[40px] items-center justify-center"
                  style={{
                    borderRadius: TILE_ICON_RADIUS,
                    backgroundColor: 'var(--success-soft)',
                  }}
                >
                  <AppIcon name="brain" size={20} color="var(--success)" />
                </div>
                <div className="flex items-center justify-between">
                  <span className="text-[13.5px] font-bold text-[var(--text-primary)]">
                    {t('assistant.memory')}
                  </span>
                  <AppIcon name="chevron-right" size={16} color="var(--text-tertiary)" />
                </div>
              </BentoCard>
            </div>

            {/* Bento Grid Row 3: Webhooks + Browser Sandbox */}
            <div className="grid grid-cols-2 gap-3">
              <BentoCard
                padding={CARD_PAD}
                contentClassName="flex min-h-[128px] flex-col justify-between"
                onClick={() => navigate(`/assistant/${assistant.id}/webhooks`)}
              >
                <div
                  className="flex size-[40px] items-center justify-center"
                  style={{
                    borderRadius: TILE_ICON_RADIUS,
                    backgroundColor: 'var(--accent-soft)',
                  }}
                >
                  <AppIcon name="link" size={20} color="var(--accent)" />
                </div>
                <div>
                  <p className="tabular-nums text-[20px] leading-tight font-bold text-[var(--text-primary)]">
                    {webhookCount}
                  </p>
                  <p className="mt-0.5 text-[12px] font-semibold text-[var(--text-secondary)]">
                    {t('webhook.title')}
                  </p>
                </div>
              </BentoCard>

              <BentoCard
                padding={CARD_PAD}
                contentClassName="flex min-h-[128px] flex-col justify-between"
                onClick={() => navigate(`/assistant/${assistant.id}/browser`)}
              >
                <div
                  className="flex size-[40px] items-center justify-center"
                  style={{
                    borderRadius: TILE_ICON_RADIUS,
                    backgroundColor: 'var(--accent-soft)',
                  }}
                >
                  <AppIcon name="browser" size={20} color="var(--accent)" />
                </div>
                <div className="flex items-center justify-between">
                  <span className="text-[13.5px] font-bold text-[var(--text-primary)]">
                    {t('assistant.browser')}
                  </span>
                  <AppIcon name="chevron-right" size={16} color="var(--text-tertiary)" />
                </div>
              </BentoCard>
            </div>

            {/* Delete BentoCard */}
            <BentoCard padding={0} radius={Radii.card} onClick={() => setDeleteOpen(true)}>
              <div className="flex h-[50px] items-center gap-3 px-4">
                <AppIcon name="trash" size={18} color="var(--danger)" />
                <span className="text-[13.5px] font-medium text-[var(--danger)]">
                  {t('assistant.delete')}
                </span>
              </div>
            </BentoCard>
          </div>
        </div>
      )}

      {/* MCP Extensions Binding Sheet */}
      <GlassModal
        visible={mcpSheetOpen}
        onClose={() => setMcpSheetOpen(false)}
        position="bottom"
        ariaLabel={t('mcp.extensions')}
      >
        <div className="pt-0.5">
          <h2 className="pb-2.5 text-center text-[15px] font-bold text-[var(--text-primary)]">
            {t('mcp.extensions')}
          </h2>

          {enabledMcpServers.length === 0 ? (
            <div className="flex flex-col items-center gap-3.5 pt-2">
              <p className="text-[13px] text-[var(--text-secondary)]">{t('mcp.noneAvailable')}</p>
              <button
                type="button"
                onClick={() => {
                  setMcpSheetOpen(false);
                  navigate('/mcp');
                }}
                className="yuki-pressable flex h-[46px] w-full items-center justify-center border-0 text-[13.5px] font-semibold text-white"
                style={{
                  borderRadius: MODAL_INNER_RADIUS,
                  backgroundColor: 'var(--accent-fill)',
                }}
              >
                {t('mcp.goAdd')}
              </button>
            </div>
          ) : (
            <>
              <div className="flex flex-col gap-0.5">
                {enabledMcpServers.map((srv) => {
                  const active = boundMcpIds.includes(srv.id);
                  return (
                    <button
                      key={srv.id}
                      type="button"
                      disabled={savingMcp}
                      onClick={() => void handleToggleMcpBinding(srv.id)}
                      className="yuki-pressable flex h-[50px] w-full items-center gap-3 border-0 bg-transparent px-1 text-left"
                    >
                      <AppIcon
                        name="extension"
                        size={18}
                        color={active ? 'var(--accent)' : 'var(--text-secondary)'}
                      />
                      <span className="min-w-0 flex-1 truncate text-[13.5px] font-medium text-[var(--text-primary)]">
                        {srv.name}
                      </span>
                      {active ? <AppIcon name="check" size={18} color="var(--accent)" /> : null}
                    </button>
                  );
                })}
              </div>

              <button
                type="button"
                onClick={() => {
                  setMcpSheetOpen(false);
                  navigate('/mcp');
                }}
                className="yuki-pressable mt-3 block w-full border-0 bg-transparent py-1 text-center text-[13px] font-semibold text-[var(--accent)]"
              >
                {t('mcp.manageAll')}
              </button>
            </>
          )}
        </div>
      </GlassModal>

      <GlassConfirmModal
        visible={deleteOpen}
        title={
          assistant ? t('common.deleteNamed', { name: assistant.name }) : t('assistant.delete')
        }
        message={t('assistant.deleteMessage')}
        confirmText={t('common.delete')}
        loading={deleting}
        onConfirm={() => void handleDelete()}
        onCancel={() => setDeleteOpen(false)}
      />
    </div>
  );
}
