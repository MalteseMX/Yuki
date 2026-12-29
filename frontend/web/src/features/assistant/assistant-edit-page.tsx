import {
  ApiError,
  concentric,
  effortToThinkingStyle,
  getThinkingStyleOptions,
  Radii,
  thinkingStyleToEffort,
  type ThinkingStyle,
} from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { GlassConfirmModal } from '@/components/glass/glass-modal.tsx';
import {
  BentoCard,
  FloatingNavCircle,
  FloatingTopBar,
} from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { GroupedInputRow, SegmentedPills } from '@/components/ui/glass-input.tsx';
import { useChatActions, useChatAssistants } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const CARD_PAD = 14;
const CARD_INNER_RADIUS = concentric(Radii.card, CARD_PAD);

export function AssistantEditPage() {
  const { t } = useAppTranslation();
  const { id: assistantId } = useParams<{ id: string }>();
  const navigate = useNavigate();
  const { assistants } = useChatAssistants();
  const { upsertAssistantLocal } = useChatActions();

  const existing = assistants.find((a) => a.id === assistantId);
  const fileInputRef = useRef<HTMLInputElement>(null);

  const [name, setName] = useState(existing?.name ?? '');
  const [bio, setBio] = useState(existing?.bio ?? '');
  const [prompt, setPrompt] = useState(existing?.systemPrompt ?? '');
  const [avatarAssetId, setAvatarAssetId] = useState<string | null>(
    existing?.avatarAssetId ?? null,
  );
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

  const handleAvatarSelected = async (file: File) => {
    if (uploadingAvatar) return;
    setUploadingAvatar(true);
    const localUrl = URL.createObjectURL(file);
    try {
      const uploaded = await yukiApi.uploadMedia({
        blob: file,
        name: file.name || `avatar-${Date.now()}.jpg`,
        mimeType: file.type || 'image/jpeg',
      });
      setAvatarAssetId(uploaded.id);
      setAvatarLocalUri(localUrl);
    } catch (err) {
      URL.revokeObjectURL(localUrl);
      toast.error(err instanceof ApiError ? err.message : t('chat.attachmentFailed'));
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
      navigate(-1);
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
        avatarAssetId,
        modelConfig: {
          ...(existing?.modelConfig ?? {}),
          reasoningEffort: thinkingStyleToEffort(thinking),
        },
      });
      upsertAssistantLocal(updated);
      navigate(-1);
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('common.saveFailed'));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="relative flex h-full flex-col bg-[var(--canvas-base)]">
      <FloatingTopBar
        left={
          <FloatingNavCircle onClick={handleBack} ariaLabel={t('common.back')} size={44}>
            <AppIcon name="back" size={20} color="var(--text-primary)" />
          </FloatingNavCircle>
        }
        center={t('assistant.edit')}
      />

      <input
        ref={fileInputRef}
        type="file"
        accept="image/*"
        className="hidden"
        onChange={(e) => {
          const f = e.target.files?.[0];
          if (f) void handleAvatarSelected(f);
          e.target.value = '';
        }}
      />

      {loadingExisting ? (
        <div className="flex flex-1 items-center justify-center">
          <Loader2 className="size-6 animate-spin text-[var(--accent)]" />
        </div>
      ) : (
        <div className="yuki-scroll yuki-scroll-with-topbar min-h-0 flex-1 overflow-y-auto px-4 pt-[calc(72px+env(safe-area-inset-top,0px))] pb-9">
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void handleSave();
            }}
            className="mx-auto flex w-full max-w-[560px] flex-col gap-3.5"
          >
            <div className="mb-1 flex flex-col items-center gap-2">
              <button
                type="button"
                disabled={uploadingAvatar}
                onClick={() => fileInputRef.current?.click()}
                className="yuki-pressable relative border-0 bg-transparent p-0"
              >
                <AvatarBadge
                  name={name || t('chat.assistant')}
                  seed={assistantId}
                  imageUrl={avatarLocalUri}
                  assetId={avatarAssetId}
                  size={84}
                />
                {uploadingAvatar ? (
                  <div className="absolute inset-0 flex items-center justify-center rounded-full bg-black/40">
                    <Loader2 className="size-5 animate-spin text-white" />
                  </div>
                ) : null}
              </button>
              <button
                type="button"
                disabled={uploadingAvatar}
                onClick={() => fileInputRef.current?.click()}
                className="yuki-pressable border-0 bg-transparent text-[13px] font-semibold text-[var(--accent)]"
              >
                {t('assistant.changeAvatar')}
              </button>
            </div>

            <BentoCard padding={0} radius={Radii.card}>
              <GroupedInputRow label={t('assistant.name')} value={name} onChangeText={setName} />
              <GroupedInputRow
                label={t('assistant.description')}
                value={bio}
                onChangeText={setBio}
              />
              <GroupedInputRow
                label={t('assistant.personality')}
                multiline
                value={prompt}
                onChangeText={setPrompt}
                isLast
              />
            </BentoCard>

            <BentoCard padding={CARD_PAD} contentClassName="flex flex-col gap-2.5">
              <p className="text-[11.5px] font-semibold text-[var(--text-secondary)]">
                {t('assistant.thinking')}
              </p>
              <SegmentedPills
                options={getThinkingStyleOptions(t)}
                value={thinking}
                onChange={setThinking}
                outerRadius={CARD_INNER_RADIUS}
              />
            </BentoCard>

            {errorMsg ? (
              <p className="text-center text-[12px] text-[var(--danger)]">{errorMsg}</p>
            ) : null}

            <button
              type="submit"
              disabled={saving || uploadingAvatar}
              className="yuki-pressable mt-1 flex h-[50px] w-full items-center justify-center border-0 text-[14px] font-semibold text-white disabled:opacity-50"
              style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
            >
              {saving ? t('common.saving') : t('common.save')}
            </button>
          </form>
        </div>
      )}

      <GlassConfirmModal
        visible={discardOpen}
        title={t('common.discardChangesTitle')}
        message={t('common.discardChangesMessage')}
        confirmText={t('common.discard')}
        cancelText={t('common.keepEditing')}
        onConfirm={() => {
          setDiscardOpen(false);
          navigate(-1);
        }}
        onCancel={() => setDiscardOpen(false)}
      />
    </div>
  );
}
