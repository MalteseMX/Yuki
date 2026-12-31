import {
  ApiError,
  getThinkingStyleOptions,
  thinkingStyleToEffort,
  type AssistantTemplate,
  type McpServer,
  type ThinkingStyle,
  type TranslationKey,
} from '@yuki/core';
import { Check, Loader2, Plus, Plug } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { FormField } from '@/components/common/form-field.tsx';
import { SegmentedControl } from '@/components/common/segmented-control.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card.tsx';
import { Input } from '@/components/ui/input.tsx';
import { Switch } from '@/components/ui/switch.tsx';
import { Textarea } from '@/components/ui/textarea.tsx';
import { WorkspaceTopBar } from '@/layouts/workspace-topbar.tsx';
import { cn } from '@/lib/cn.ts';
import { useChatActions } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

interface PersonaStarter {
  id: string;
  label: TranslationKey;
  name: TranslationKey;
  bio: TranslationKey;
  prompt: TranslationKey;
  webSearch: boolean;
  thinking: ThinkingStyle;
}

const PERSONA_STARTERS: readonly PersonaStarter[] = [
  {
    id: 'general',
    label: 'assistant.preset.productivityTitle',
    name: 'assistant.preset.productivityName',
    bio: 'assistant.preset.productivityDescription',
    prompt: 'assistant.preset.productivityPrompt',
    webSearch: true,
    thinking: 'balanced',
  },
  {
    id: 'briefing',
    label: 'assistant.preset.newsTitle',
    name: 'assistant.preset.newsName',
    bio: 'assistant.preset.newsDescription',
    prompt: 'assistant.preset.newsPrompt',
    webSearch: true,
    thinking: 'fast',
  },
  {
    id: 'english',
    label: 'assistant.preset.englishTitle',
    name: 'assistant.preset.englishName',
    bio: 'assistant.preset.englishDescription',
    prompt: 'assistant.preset.englishPrompt',
    webSearch: false,
    thinking: 'fast',
  },
  {
    id: 'coder',
    label: 'assistant.preset.codeTitle',
    name: 'assistant.preset.codeName',
    bio: 'assistant.preset.codeDescription',
    prompt: 'assistant.preset.codePrompt',
    webSearch: true,
    thinking: 'deep',
  },
];

export function AssistantNewPage() {
  const { t } = useAppTranslation();
  const navigate = useNavigate();
  const { upsertAssistantLocal } = useChatActions();

  const [templates, setTemplates] = useState<AssistantTemplate[]>([]);
  const [creatingTplId, setCreatingTplId] = useState<string | null>(null);

  const [name, setName] = useState('');
  const [bio, setBio] = useState('');
  const [prompt, setPrompt] = useState('');
  const [thinking, setThinking] = useState<ThinkingStyle>('balanced');
  const [webSearch, setWebSearch] = useState(true);
  const [mcpServers, setMcpServers] = useState<McpServer[]>([]);
  const [selectedMcpIds, setSelectedMcpIds] = useState<string[]>([]);
  const [errorMsg, setErrorMsg] = useState('');
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    let active = true;
    Promise.all([
      yukiApi.listTemplates().catch(() => ({ items: [] })),
      yukiApi.listMcpServers().catch(() => ({ items: [] })),
    ]).then(([tplRes, mcpRes]) => {
      if (!active) return;
      const sorted = (tplRes.items ?? []).toSorted((a, b) => a.sortOrder - b.sortOrder);
      setTemplates(sorted);
      setMcpServers((mcpRes.items ?? []).filter((s) => s.enabled));
    });
    return () => {
      active = false;
    };
  }, []);

  const applyStarter = (starter: PersonaStarter) => {
    setName(t(starter.name));
    setBio(t(starter.bio));
    setPrompt(t(starter.prompt));
    setWebSearch(starter.webSearch);
    setThinking(starter.thinking);
    setErrorMsg('');
  };

  const handleQuickCreateTemplate = async (tpl: AssistantTemplate) => {
    if (creatingTplId) return;
    setCreatingTplId(tpl.id);
    try {
      const created = await yukiApi.createAssistant({ templateId: tpl.id });
      upsertAssistantLocal(created);
      navigate(`/chat/${created.id}`, { replace: true });
    } catch (err) {
      const msg = err instanceof ApiError ? err.message : t('assistant.addFailed');
      setErrorMsg(msg);
      toast.error(msg);
    } finally {
      setCreatingTplId(null);
    }
  };

  const toggleMcp = (id: string) => {
    setSelectedMcpIds((prev) =>
      prev.includes(id) ? prev.filter((item) => item !== id) : [...prev, id],
    );
  };

  const handleCreate = async () => {
    if (!name.trim()) {
      setErrorMsg(t('assistant.chooseName'));
      return;
    }
    setErrorMsg('');
    setSaving(true);
    try {
      const created = await yukiApi.createAssistant({
        name: name.trim(),
        bio: bio.trim(),
        systemPrompt: prompt.trim() || undefined,
        modelConfig: { reasoningEffort: thinkingStyleToEffort(thinking) },
        toolConfig: {
          tavilyEnabled: webSearch,
          mcpIds: selectedMcpIds,
          reviewPolicy: 'default',
        },
      });
      upsertAssistantLocal(created);
      navigate(`/chat/${created.id}`, { replace: true });
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('assistant.createFailed'));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="flex h-full flex-col bg-(--bg-grouped)">
      <WorkspaceTopBar title={t('assistant.new')} onBack={() => navigate(-1)} />

      <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void handleCreate();
          }}
          className="mx-auto flex w-full max-w-2xl flex-col gap-6"
        >
          {/* Templates Grid */}
          {templates.length > 0 ? (
            <section className="space-y-2.5">
              <h2 className="text-[12.5px] font-semibold tracking-tight text-muted-foreground">
                {t('assistant.templates')}
              </h2>
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
                {templates.map((tpl) => {
                  const busy = creatingTplId === tpl.id;
                  return (
                    <button
                      key={tpl.id}
                      type="button"
                      disabled={busy}
                      onClick={() => void handleQuickCreateTemplate(tpl)}
                      className="group flex flex-col justify-between gap-2.5 rounded-2xl bg-(--bg-cell) p-4 text-left transition-colors hover:bg-(--fill-1) disabled:opacity-60"
                    >
                      <div className="flex items-start justify-between gap-2">
                        <AvatarBadge
                          name={tpl.name}
                          seed={tpl.id}
                          imageUrl={tpl.avatarUrl || null}
                          size={40}
                        />
                        <span className="flex size-7 items-center justify-center rounded-full bg-(--accent-soft) text-(--accent) transition-colors group-hover:bg-(--accent) group-hover:text-white">
                          {busy ? (
                            <Loader2 className="size-3.5 animate-spin" />
                          ) : (
                            <Plus className="size-3.5" />
                          )}
                        </span>
                      </div>
                      <div className="space-y-0.5">
                        <p className="truncate text-[13.5px] font-semibold text-foreground">
                          {tpl.name}
                        </p>
                        <p className="line-clamp-2 text-[12px] leading-relaxed text-muted-foreground">
                          {tpl.bio || t('assistant.startFromTemplate')}
                        </p>
                      </div>
                    </button>
                  );
                })}
              </div>
            </section>
          ) : null}

          {/* Quick-fill starters */}
          <section className="space-y-2">
            <h2 className="text-[12.5px] font-semibold tracking-tight text-muted-foreground">
              {t('assistant.inspiration')}
            </h2>
            <div className="flex flex-wrap gap-2">
              {PERSONA_STARTERS.map((starter) => {
                const active = name === t(starter.name);
                return (
                  <button
                    key={starter.id}
                    type="button"
                    onClick={() => applyStarter(starter)}
                    className={cn(
                      'inline-flex h-8 items-center rounded-full border-0 px-3.5 text-[12.5px] font-medium transition-colors',
                      active
                        ? 'bg-(--accent) text-white'
                        : 'bg-(--bg-cell) text-foreground hover:bg-(--fill-2)',
                    )}
                  >
                    {t(starter.label)}
                  </button>
                );
              })}
            </div>
          </section>

          {/* Identity Card */}
          <Card>
            <CardContent className="space-y-4">
              <FormField htmlFor="assistant-name" label={t('assistant.name')} required>
                <Input
                  id="assistant-name"
                  placeholder={t('assistant.nameHint')}
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                />
              </FormField>

              <FormField htmlFor="assistant-bio" label={t('assistant.description')}>
                <Input
                  id="assistant-bio"
                  placeholder={t('assistant.descriptionHint')}
                  value={bio}
                  onChange={(e) => setBio(e.target.value)}
                />
              </FormField>

              <FormField htmlFor="assistant-prompt" label={t('assistant.personality')}>
                <Textarea
                  id="assistant-prompt"
                  rows={4}
                  placeholder={t('assistant.personalityHint')}
                  value={prompt}
                  onChange={(e) => setPrompt(e.target.value)}
                />
              </FormField>
            </CardContent>
          </Card>

          {/* Capabilities Card */}
          <Card>
            <CardContent className="space-y-5">
              <div className="flex items-center justify-between gap-4">
                <span className="text-[13.5px] font-medium text-foreground">
                  {t('assistant.webSearch')}
                </span>
                <Switch
                  checked={webSearch}
                  onCheckedChange={setWebSearch}
                  aria-label={t('assistant.webSearch')}
                />
              </div>

              <div className="space-y-2">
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
              </div>
            </CardContent>
          </Card>

          {/* MCP Extensions */}
          {mcpServers.length > 0 ? (
            <Card>
              <CardHeader>
                <CardTitle>{t('mcp.enable')}</CardTitle>
              </CardHeader>
              <CardContent className="divide-y divide-(--border-subtle) p-0">
                {mcpServers.map((srv) => {
                  const selected = selectedMcpIds.includes(srv.id);
                  return (
                    <button
                      key={srv.id}
                      type="button"
                      onClick={() => toggleMcp(srv.id)}
                      className="flex h-12 w-full items-center gap-3 border-0 bg-transparent px-5 text-left transition-colors hover:bg-(--fill-1)"
                    >
                      <Plug
                        className={cn(
                          'size-4 shrink-0',
                          selected ? 'text-(--accent)' : 'text-muted-foreground',
                        )}
                      />
                      <span className="min-w-0 flex-1 truncate text-[13.5px] font-medium text-foreground">
                        {srv.name}
                      </span>
                      {selected ? <Check className="size-4 shrink-0 text-(--accent)" /> : null}
                    </button>
                  );
                })}
              </CardContent>
            </Card>
          ) : null}

          {errorMsg ? (
            <p role="alert" className="text-center text-[12.5px] font-medium text-(--status-danger-fg)">
              {errorMsg}
            </p>
          ) : null}

          <div className="flex items-center justify-end gap-2.5 pt-1">
            <Button type="button" variant="outline" onClick={() => navigate(-1)}>
              {t('common.cancel')}
            </Button>
            <Button type="submit" disabled={saving}>
              {saving ? (
                <>
                  <Loader2 className="size-4 animate-spin" />
                  {t('assistant.creating')}
                </>
              ) : (
                t('assistant.createAndChat')
              )}
            </Button>
          </div>
        </form>
      </div>
    </div>
  );
}
