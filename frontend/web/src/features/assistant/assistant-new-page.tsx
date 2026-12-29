import {
  ApiError,
  concentric,
  getThinkingStyleOptions,
  Radii,
  thinkingStyleToEffort,
  type AssistantTemplate,
  type McpServer,
  type ThinkingStyle,
  type TranslationKey,
} from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import {
  BentoCard,
  FloatingNavCircle,
  FloatingTopBar,
} from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { AppleSwitch, GroupedInputRow, SegmentedPills } from '@/components/ui/glass-input.tsx';
import { useChatActions } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const CARD_PAD = 14;
const CARD_INNER_RADIUS = concentric(Radii.card, CARD_PAD);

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
    <div className="relative flex h-full flex-col bg-[var(--canvas-base)]">
      <FloatingTopBar
        left={
          <FloatingNavCircle onClick={() => navigate(-1)} ariaLabel={t('common.cancel')} size={44}>
            <AppIcon name="close" size={20} color="var(--text-primary)" />
          </FloatingNavCircle>
        }
        center={t('assistant.new')}
      />

      <div className="yuki-scroll yuki-scroll-with-topbar min-h-0 flex-1 overflow-y-auto px-4 pt-[calc(72px+env(safe-area-inset-top,0px))] pb-9">
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void handleCreate();
          }}
          className="mx-auto flex w-full max-w-[560px] flex-col gap-3.5"
        >
          {/* Templates strip */}
          {templates.length > 0 ? (
            <div className="flex flex-col gap-2">
              <p className="ml-3 text-[12px] font-semibold text-[var(--text-secondary)]">
                {t('assistant.templates')}
              </p>
              <div className="flex gap-2.5 overflow-x-auto pb-1">
                {templates.map((tpl) => {
                  const busy = creatingTplId === tpl.id;
                  return (
                    <BentoCard
                      key={tpl.id}
                      padding={14}
                      radius={Radii.card}
                      className="w-[158px] shrink-0"
                      contentClassName="flex min-h-[132px] flex-col justify-between gap-1.5"
                      onClick={() => void handleQuickCreateTemplate(tpl)}
                    >
                      <div className="flex items-start justify-between">
                        <AvatarBadge
                          name={tpl.name}
                          seed={tpl.id}
                          imageUrl={tpl.avatarUrl || null}
                          size={42}
                        />
                        {busy ? (
                          <Loader2 className="size-4 animate-spin text-[var(--accent)]" />
                        ) : (
                          <AppIcon name="plus" size={18} color="var(--accent)" />
                        )}
                      </div>
                      <p className="mt-1 truncate text-[13.5px] font-bold text-[var(--text-primary)]">
                        {tpl.name}
                      </p>
                      <p className="line-clamp-2 text-[11.5px] leading-[17px] text-[var(--text-secondary)]">
                        {tpl.bio || t('assistant.startFromTemplate')}
                      </p>
                    </BentoCard>
                  );
                })}
              </div>
            </div>
          ) : null}

          {/* Persona inspiration chips */}
          <div className="flex flex-col gap-2">
            <p className="ml-3 text-[12px] font-semibold text-[var(--text-secondary)]">
              {t('assistant.inspiration')}
            </p>
            <div className="flex gap-2 overflow-x-auto pb-1">
              {PERSONA_STARTERS.map((starter) => {
                const active = name === t(starter.name);
                return (
                  <button
                    key={starter.id}
                    type="button"
                    onClick={() => applyStarter(starter)}
                    className="yuki-pressable flex h-[36px] shrink-0 items-center justify-center rounded-full border-0 px-3.5 text-[12.5px] font-semibold"
                    style={{
                      backgroundColor: active ? 'var(--accent-fill)' : 'var(--card-surface)',
                      color: active ? '#FFFFFF' : 'var(--text-primary)',
                    }}
                  >
                    {t(starter.label)}
                  </button>
                );
              })}
            </div>
          </div>

          <BentoCard padding={0} radius={Radii.card}>
            <GroupedInputRow
              label={t('assistant.name')}
              placeholder={t('assistant.nameHint')}
              value={name}
              onChangeText={setName}
            />
            <GroupedInputRow
              label={t('assistant.description')}
              placeholder={t('assistant.descriptionHint')}
              value={bio}
              onChangeText={setBio}
            />
            <GroupedInputRow
              label={t('assistant.personality')}
              placeholder={t('assistant.personalityHint')}
              multiline
              value={prompt}
              onChangeText={setPrompt}
              isLast
            />
          </BentoCard>

          <BentoCard padding={CARD_PAD} contentClassName="flex flex-col gap-4">
            <div className="flex items-center justify-between">
              <span className="text-[13.5px] font-semibold text-[var(--text-primary)]">
                {t('assistant.webSearch')}
              </span>
              <AppleSwitch checked={webSearch} onChange={setWebSearch} />
            </div>

            <div>
              <p className="mb-2 text-[11.5px] font-semibold text-[var(--text-secondary)]">
                {t('assistant.thinking')}
              </p>
              <SegmentedPills
                options={getThinkingStyleOptions(t)}
                value={thinking}
                onChange={setThinking}
                outerRadius={CARD_INNER_RADIUS}
              />
            </div>
          </BentoCard>

          {mcpServers.length > 0 ? (
            <div className="flex flex-col gap-2">
              <p className="ml-3 text-[12px] font-semibold text-[var(--text-secondary)]">
                {t('mcp.enable')}
              </p>
              <BentoCard padding={0} radius={Radii.card} contentClassName="py-1">
                {mcpServers.map((srv) => {
                  const selected = selectedMcpIds.includes(srv.id);
                  return (
                    <button
                      key={srv.id}
                      type="button"
                      onClick={() => toggleMcp(srv.id)}
                      className="yuki-pressable flex h-[50px] w-full items-center gap-3 border-0 bg-transparent px-4 text-left"
                    >
                      <AppIcon
                        name="extension"
                        size={18}
                        color={selected ? 'var(--accent)' : 'var(--text-secondary)'}
                      />
                      <span className="min-w-0 flex-1 truncate text-[13.5px] font-medium text-[var(--text-primary)]">
                        {srv.name}
                      </span>
                      {selected ? <AppIcon name="check" size={18} color="var(--accent)" /> : null}
                    </button>
                  );
                })}
              </BentoCard>
            </div>
          ) : null}

          {errorMsg ? (
            <p className="text-center text-[12px] text-[var(--danger)]">{errorMsg}</p>
          ) : null}

          <button
            type="submit"
            disabled={saving}
            className="yuki-pressable mt-1 flex h-[50px] w-full items-center justify-center border-0 text-[14px] font-semibold text-white disabled:opacity-50"
            style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
          >
            {saving ? t('assistant.creating') : t('assistant.createAndChat')}
          </button>
        </form>
      </div>
    </div>
  );
}
