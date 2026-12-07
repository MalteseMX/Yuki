import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import {
  Bot,
  Calendar,
  FileText,
  MessageSquare,
  Plus,
  Search,
  Wrench,
} from 'lucide-react';
import { api } from '@/lib/api';
import { useAuthStore } from '@/store/authStore';
import { useWorkbenchStore } from '@/store/workbenchStore';

export function SearchSidebar() {
  const [query, setQuery] = useState('');
  const { openConversationTab, openFileTab } = useWorkbenchStore();
  const trimmed = query.trim();

  const convSearch = useQuery({
    queryKey: ['search', 'conversations', trimmed],
    queryFn: () => api.listConversations({ q: trimmed, limit: 15 }),
    enabled: trimmed.length > 0,
  });

  const fileSearch = useQuery({
    queryKey: ['search', 'workspace', trimmed],
    queryFn: () => api.workspaceSearch(trimmed, 20),
    enabled: trimmed.length > 0,
  });

  return (
    <div className="space-y-3 pt-1">
      <div className="px-1.5">
        <div className="flex items-center gap-2 rounded-lg border border-white/[0.09] bg-[#0d0f12] px-2.5 py-1.5 focus-within:border-sky-400/50">
          <Search className="h-3.5 w-3.5 text-zinc-500" />
          <input
            autoFocus
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="搜索会话或工作区文件..."
            className="w-full bg-transparent text-xs text-white placeholder-zinc-500 outline-none"
          />
        </div>
      </div>

      {!trimmed ? (
        <div className="px-3 py-8 text-center text-xs text-zinc-500">
          输入关键词检索历史会话与工作区内容
        </div>
      ) : (
        <div className="space-y-4">
          <div>
            <div className="px-2.5 pb-1 text-[11px] font-medium text-zinc-500">会话</div>
            {(convSearch.data ?? []).length === 0 ? (
              <div className="px-2.5 py-1 text-[11px] text-zinc-600">无匹配会话</div>
            ) : (
              (convSearch.data ?? []).map((c) => (
                <button
                  key={c.id}
                  type="button"
                  onClick={() => openConversationTab(c.id, c.title)}
                  className="flex w-full items-center gap-2 rounded-lg px-2.5 py-1.5 text-left text-xs text-zinc-300 hover:bg-white/[0.05] hover:text-white"
                >
                  <MessageSquare className="h-3.5 w-3.5 shrink-0 text-sky-400" />
                  <span className="truncate">{c.title}</span>
                </button>
              ))
            )}
          </div>

          <div>
            <div className="px-2.5 pb-1 text-[11px] font-medium text-zinc-500">工作区文件</div>
            {(fileSearch.data ?? []).length === 0 ? (
              <div className="px-2.5 py-1 text-[11px] text-zinc-600">无匹配文件</div>
            ) : (
              (fileSearch.data ?? []).map((hit) => (
                <button
                  key={`${hit.node.path}:${hit.lineNumber}`}
                  type="button"
                  onClick={() => openFileTab(hit.node.path)}
                  className="block w-full rounded-lg px-2.5 py-1.5 text-left transition hover:bg-white/[0.05]"
                >
                  <div className="flex items-center gap-1.5 text-xs text-zinc-200">
                    <FileText className="h-3.5 w-3.5 shrink-0 text-sky-400" />
                    <span className="truncate font-mono">{hit.node.path}</span>
                  </div>
                  {hit.snippet && (
                    <div className="mt-0.5 truncate pl-5 text-[11px] text-zinc-500">{hit.snippet}</div>
                  )}
                </button>
              ))
            )}
          </div>
        </div>
      )}
    </div>
  );
}

export function SchedulesSidebar() {
  const [demoEnabled, setDemoEnabled] = useState({ morning: true, weekly: true });

  return (
    <div className="space-y-4 pt-1">
      <div className="flex items-center justify-between px-2.5">
        <span className="text-[11px] font-medium text-zinc-500">日程预览（Phase 5 接入后端）</span>
        <span className="text-zinc-600">
          <Plus className="h-3.5 w-3.5" />
        </span>
      </div>

      <div className="space-y-2 px-1">
        <div className="px-1.5 text-[11px] text-zinc-500">明天</div>
        <div className="flex items-center justify-between gap-2 rounded-xl border border-white/[0.07] bg-[#16181c] px-3 py-2.5">
          <div className="min-w-0">
            <div className="flex items-center gap-2 text-xs font-medium text-zinc-100">
              <span className="truncate">Morning briefing</span>
              <span className="font-mono text-[11px] text-zinc-400">09:00</span>
            </div>
            <div className="mt-0.5 truncate text-[11px] text-zinc-500">
              整理今日专注事项并同步至工作区
            </div>
          </div>
          <SkyToggle
            checked={demoEnabled.morning}
            onChange={(v) => setDemoEnabled((s) => ({ ...s, morning: v }))}
          />
        </div>

        <div className="px-1.5 pt-2 text-[11px] text-zinc-500">周五</div>
        <div className="flex items-center justify-between gap-2 rounded-xl border border-white/[0.07] bg-[#16181c] px-3 py-2.5">
          <div className="min-w-0">
            <div className="flex items-center gap-2 text-xs font-medium text-zinc-100">
              <span className="truncate">Weekly reflection</span>
              <span className="font-mono text-[11px] text-zinc-400">16:00</span>
            </div>
            <div className="mt-0.5 truncate text-[11px] text-zinc-500">
              回顾本周成果并生成下周计划
            </div>
          </div>
          <SkyToggle
            checked={demoEnabled.weekly}
            onChange={(v) => setDemoEnabled((s) => ({ ...s, weekly: v }))}
          />
        </div>
      </div>
    </div>
  );
}

export function ExtensionsSidebar() {
  const builtinTools = [
    'workspace_list',
    'workspace_read',
    'workspace_write',
    'workspace_edit',
    'workspace_delete',
    'workspace_grep',
  ];

  return (
    <div className="space-y-4 px-1 pt-1">
      <div>
        <div className="px-1.5 pb-1.5 text-[11px] font-medium text-zinc-500">已激活工作区工具</div>
        <div className="space-y-1">
          {builtinTools.map((name) => (
            <div
              key={name}
              className="flex items-center gap-2 rounded-lg bg-[#16181c]/70 px-2.5 py-1.5 text-xs text-zinc-300"
            >
              <Wrench className="h-3.5 w-3.5 text-sky-400" />
              <span className="font-mono text-[11px]">{name}</span>
            </div>
          ))}
        </div>
      </div>

      <div className="rounded-xl border border-white/[0.07] bg-[#15171b] p-3 text-[11px] leading-relaxed text-zinc-400">
        <div className="mb-1 flex items-center gap-1.5 font-medium text-zinc-200">
          <Bot className="h-3.5 w-3.5 text-sky-400" />
          后续阶段扩展
        </div>
        全局记忆（L1–L3）、Telegram / Discord 推送、多 Agent 角色编排与 MCP 服务将在 Phase 5–6 接入。
      </div>
    </div>
  );
}

export function SettingsTabView() {
  const user = useAuthStore((s) => s.user);
  const credits = useAuthStore((s) => s.credits);

  return (
    <div className="h-full overflow-y-auto bg-[#0b0c0e] px-8 py-8">
      <div className="mx-auto max-w-[680px] space-y-6">
        <div>
          <h1 className="text-base font-semibold text-white">工作台设置</h1>
          <p className="mt-1 text-xs text-zinc-500">账号、计费额度与外部渠道推送配置</p>
        </div>

        <section className="rounded-2xl border border-white/[0.08] bg-[#131519] p-5">
          <h2 className="mb-3 text-xs font-medium text-zinc-400">账号信息</h2>
          <dl className="grid grid-cols-2 gap-4 text-xs">
            <div>
              <dt className="text-zinc-500">昵称</dt>
              <dd className="mt-1 text-zinc-100">{user?.displayName}</dd>
            </div>
            <div>
              <dt className="text-zinc-500">邮箱</dt>
              <dd className="mt-1 text-zinc-100">{user?.email}</dd>
            </div>
            <div>
              <dt className="text-zinc-500">时区</dt>
              <dd className="mt-1 font-mono text-zinc-200">{user?.timezone}</dd>
            </div>
            <div>
              <dt className="text-zinc-500">可用余额</dt>
              <dd className="mt-1 font-mono text-sky-300">
                ${credits ? (credits.availableMicros / 1_000_000).toFixed(4) : '0.0000'}
              </dd>
            </div>
          </dl>
        </section>

        <section className="rounded-2xl border border-white/[0.08] bg-[#131519] p-5">
          <div className="flex items-center gap-2 text-xs font-medium text-zinc-200">
            <Calendar className="h-4 w-4 text-sky-400" />
            Bot 推送渠道（Telegram / Discord）
          </div>
          <p className="mt-2 text-xs leading-relaxed text-zinc-400">
            外部通知渠道（`send_message` 工具）将在 Phase 5 接入后端后开放绑定与连通性测试。
          </p>
        </section>
      </div>
    </div>
  );
}

function SkyToggle({ checked, onChange }: { checked: boolean; onChange: (next: boolean) => void }) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      onClick={() => onChange(!checked)}
      className={`relative inline-flex h-5 w-9 shrink-0 cursor-pointer items-center rounded-full transition ${
        checked ? 'bg-sky-500' : 'bg-zinc-700'
      }`}
    >
      <span
        className={`inline-block h-3.5 w-3.5 transform rounded-full bg-white shadow transition ${
          checked ? 'translate-x-[18px]' : 'translate-x-[3px]'
        }`}
      />
    </button>
  );
}
