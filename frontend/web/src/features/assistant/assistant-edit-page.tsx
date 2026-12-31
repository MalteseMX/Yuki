import {
  ApiError,
  effortToThinkingStyle,
  getThinkingStyleOptions,
  thinkingStyleToEffort,
  type ThinkingStyle,
} from '@yuki/core';
import { Camera, Loader2 } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { FormField } from '@/components/common/form-field.tsx';
import { SegmentedControl } from '@/components/common/segmented-control.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Card, CardContent } from '@/components/ui/card.tsx';
import { Input } from '@/components/ui/input.tsx';
import { Textarea } from '@/components/ui/textarea.tsx';
import { WorkspaceTopBar } from '@/layouts/workspace-topbar.tsx';
import { useChatActions, useChatAssistants } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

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
      toast.success(t('common.save'));
      navigate(-1);
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('common.saveFailed'));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="flex h-full flex-col bg-(--bg-grouped)">
      <WorkspaceTopBar
        title={t('assistant.edit')}
        onBack={handleBack}
        actions={
          <Button
            type="button"
            size="sm"
            disabled={saving || uploadingAvatar || loadingExisting}
            onClick={() => void handleSave()}
          >
            {saving ? t('common.saving') : t('common.save')}
          </Button>
        }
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
          <Loader2 className="size-6 animate-spin text-(--accent)" />
        </div>
      ) : (
        <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto px-6 py-6">
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void handleSave();
            }}
            className="mx-auto flex w-full max-w-2xl flex-col gap-5"
          >
            <Card>
              <CardContent className="flex items-center gap-4">
                <button
                  type="button"
                  disabled={uploadingAvatar}
                  onClick={() => fileInputRef.current?.click()}
                  className="group relative rounded-full border-0 bg-transparent p-0"
                >
                  <AvatarBadge
                    name={name || t('chat.assistant')}
                    seed={assistantId}
                    imageUrl={avatarLocalUri}
                    assetId={avatarAssetId}
                    size={68}
                  />
                  <span className="absolute inset-0 flex items-center justify-center rounded-full bg-black/40 opacity-0 transition-opacity group-hover:opacity-100">
                    {uploadingAvatar ? (
                      <Loader2 className="size-5 animate-spin text-white" />
                    ) : (
                      <Camera className="size-5 text-white" />
                    )}
                  </span>
                </button>
                <div className="space-y-1">
                  <p className="text-[14px] font-semibold text-foreground">
                    {name || t('chat.assistant')}
                  </p>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    disabled={uploadingAvatar}
                    onClick={() => fileInputRef.current?.click()}
                  >
                    {t('assistant.changeAvatar')}
                  </Button>
                </div>
              </CardContent>
            </Card>

            <Card>
              <CardContent className="space-y-4">
                <FormField htmlFor="edit-assistant-name" label={t('assistant.name')} required>
                  <Input
                    id="edit-assistant-name"
                    value={name}
                    onChange={(e) => setName(e.target.value)}
                  />
                </FormField>

                <FormField htmlFor="edit-assistant-bio" label={t('assistant.description')}>
                  <Input
                    id="edit-assistant-bio"
                    value={bio}
                    onChange={(e) => setBio(e.target.value)}
                  />
                </FormField>

                <FormField htmlFor="edit-assistant-prompt" label={t('assistant.personality')}>
                  <Textarea
                    id="edit-assistant-prompt"
                    rows={5}
                    value={prompt}
                    onChange={(e) => setPrompt(e.target.value)}
                  />
                </FormField>
              </CardContent>
            </Card>

            <Card>
              <CardContent className="space-y-2.5">
                <p className="text-[13px] font-medium text-foreground">
                  {t('assistant.thinking')}
                </p>
                <SegmentedControl
                  value={thinking}
                  onValueChange={setThinking}
                  options={[...getThinkingStyleOptions(t)]}
                  ariaLabel={t('assistant.thinking')}
                  className="w-full [&>button]:flex-1"
                />
              </CardContent>
            </Card>

            {errorMsg ? (
              <p role="alert" className="text-center text-[12.5px] font-medium text-(--status-danger-fg)">
                {errorMsg}
              </p>
            ) : null}

            <div className="flex items-center justify-end gap-2.5">
              <Button type="button" variant="outline" onClick={handleBack}>
                {t('common.cancel')}
              </Button>
              <Button type="submit" disabled={saving || uploadingAvatar}>
                {saving ? t('common.saving') : t('common.save')}
              </Button>
            </div>
          </form>
        </div>
      )}

      <ConfirmDialog
        open={discardOpen}
        onOpenChange={setDiscardOpen}
        title={t('common.discardChangesTitle')}
        description={t('common.discardChangesMessage')}
        confirmLabel={t('common.discard')}
        cancelLabel={t('common.keepEditing')}
        onConfirm={() => {
          setDiscardOpen(false);
          navigate(-1);
        }}
      />
    </div>
  );
}
