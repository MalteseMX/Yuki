import { getAppLanguage, translate as t, type AppLanguage } from '../i18n/index.ts';
import type {
  AssistantSchedule,
  AssistantStatus,
  Message,
  ReasoningEffort,
  ToolApproval,
} from '../types/api.ts';

const DATE_OPTIONS = {
  numeric: { month: 'numeric', day: 'numeric' },
  short: { month: 'short', day: 'numeric' },
  withWeekday: { weekday: 'short', month: 'short', day: 'numeric' },
  month: { month: 'long', year: 'numeric' },
  weekday: { weekday: 'short' },
  narrowWeekday: { weekday: 'narrow' },
} as const satisfies Record<string, Intl.DateTimeFormatOptions>;

const dateFormatters = new Map<string, Intl.DateTimeFormat>();

function formatDate(
  date: Date,
  style: keyof typeof DATE_OPTIONS,
  includeYear = false,
  locale: AppLanguage = getAppLanguage(),
): string {
  const key = `${locale}:${style}:${includeYear}`;
  let formatter = dateFormatters.get(key);
  if (!formatter) {
    const options = includeYear
      ? { ...DATE_OPTIONS[style], year: 'numeric' as const }
      : DATE_OPTIONS[style];
    formatter = new Intl.DateTimeFormat(locale, options);
    dateFormatters.set(key, formatter);
  }
  return formatter.format(date);
}

export const WEEKDAYS_MONDAY_FIRST = [1, 2, 3, 4, 5, 6, 0] as const;

export function formatWeekday(day: number, compact = false, locale = getAppLanguage()): string {
  const useNarrow = compact && ['zh-CN', 'zh-TW', 'ja', 'ko'].includes(locale);
  return formatDate(
    new Date(2024, 0, 7 + day),
    useNarrow ? 'narrowWeekday' : 'weekday',
    false,
    locale,
  );
}

export function formatCalendarMonth(year: number, month: number, locale = getAppLanguage()): string {
  return formatDate(new Date(year, month, 1), 'month', false, locale);
}

export function formatWeeklySchedule(
  days: readonly number[],
  time: string,
  translate = t,
  locale = getAppLanguage(),
): string {
  if (days.length === 5 && !days.includes(0) && !days.includes(6)) {
    return translate('schedule.weekdays', { time });
  }
  if (days.length === 0) return translate('schedule.everyWeek', { time });
  const labels = days.map((day) => formatWeekday(day, false, locale));
  return translate('schedule.onWeekdays', {
    days: labels.join(['zh-CN', 'zh-TW', 'ja'].includes(locale) ? '、' : ', '),
    time,
  });
}

export function formatRelativeTime(
  iso: string | null | undefined,
  translate: typeof t,
  locale: AppLanguage,
): string {
  if (!iso) return '';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '';

  const now = new Date();
  const sameDay =
    date.getFullYear() === now.getFullYear() &&
    date.getMonth() === now.getMonth() &&
    date.getDate() === now.getDate();

  if (sameDay) {
    return `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`;
  }

  const yesterday = new Date(now);
  yesterday.setDate(now.getDate() - 1);
  const isYesterday =
    date.getFullYear() === yesterday.getFullYear() &&
    date.getMonth() === yesterday.getMonth() &&
    date.getDate() === yesterday.getDate();

  if (isYesterday) {
    return translate('calendar.yesterday');
  }

  return formatDate(date, 'numeric', date.getFullYear() !== now.getFullYear(), locale);
}

export function formatClockTime(iso?: string | null): string {
  if (!iso) return '';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '';
  return `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`;
}

const CHAT_TIMESTAMP_GAP_MS = 5 * 60 * 1000;

export function formatChatTimestamp(
  iso: string | null | undefined,
  translate: typeof t,
  locale: AppLanguage,
): string {
  if (!iso) return '';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '';

  const clock = formatClockTime(iso);
  const now = new Date();
  const sameDay =
    date.getFullYear() === now.getFullYear() &&
    date.getMonth() === now.getMonth() &&
    date.getDate() === now.getDate();
  if (sameDay) return clock;

  const yesterday = new Date(now);
  yesterday.setDate(now.getDate() - 1);
  const isYesterday =
    date.getFullYear() === yesterday.getFullYear() &&
    date.getMonth() === yesterday.getMonth() &&
    date.getDate() === yesterday.getDate();
  if (isYesterday) return translate('calendar.yesterdayAt', { time: clock });
  return `${formatDate(date, 'short', date.getFullYear() !== now.getFullYear(), locale)} ${clock}`;
}

export function shouldShowChatTimestamp(
  currentIso?: string | null,
  previousIso?: string | null,
): boolean {
  if (!currentIso) return false;
  const current = new Date(currentIso);
  if (Number.isNaN(current.getTime())) return false;

  if (!previousIso) return true;
  const previous = new Date(previousIso);
  if (Number.isNaN(previous.getTime())) return true;

  const sameDay =
    current.getFullYear() === previous.getFullYear() &&
    current.getMonth() === previous.getMonth() &&
    current.getDate() === previous.getDate();
  if (!sameDay) return true;

  return current.getTime() - previous.getTime() >= CHAT_TIMESTAMP_GAP_MS;
}

export function formatAssistantLiveStatus(
  status: AssistantStatus | undefined,
  activeToolName: string | null | undefined,
  translate: typeof t,
): string {
  if (activeToolName) {
    if (activeToolName === 'web_search' || activeToolName.startsWith('browser_')) {
      return translate('chat.researching');
    }
    if (
      activeToolName.startsWith('core_memory_') ||
      activeToolName.startsWith('memory_') ||
      activeToolName.startsWith('context_')
    ) {
      return translate('chat.organizing');
    }
    if (
      activeToolName.startsWith('sandbox_') ||
      activeToolName.startsWith('workspace_') ||
      activeToolName === 'run_code' ||
      activeToolName === 'spawn_subagent'
    ) {
      return translate('chat.working');
    }
    if (activeToolName.startsWith('mcp_') || activeToolName.startsWith('mcp.')) {
      return translate('chat.usingMcp');
    }
    if (activeToolName === 'send_message') {
      return translate('chat.typing');
    }
    return translate('chat.processing');
  }

  switch (status) {
    case 'typing':
      return translate('chat.typing');
    case 'running_tool':
      return translate('chat.processing');
    case 'compacting':
      return translate('chat.organizing');
    default:
      return '';
  }
}

export function normalizeApprovalEvent(
  raw: Record<string, unknown> | null | undefined,
  fallbackAssistantId?: string,
): ToolApproval | null {
  if (!raw) return null;
  const payload =
    raw.approval && typeof raw.approval === 'object'
      ? (raw.approval as Record<string, unknown>)
      : raw;
  const id =
    typeof payload.id === 'string' && payload.id
      ? payload.id
      : typeof payload.approvalId === 'string' && payload.approvalId
        ? payload.approvalId
        : '';
  const assistantId =
    typeof payload.assistantId === 'string' && payload.assistantId
      ? payload.assistantId
      : (fallbackAssistantId ?? '');
  if (!id || !assistantId) return null;

  const statusRaw = typeof payload.status === 'string' ? payload.status : 'pending';
  const status: ToolApproval['status'] =
    statusRaw === 'approved' || statusRaw === 'rejected' || statusRaw === 'expired'
      ? statusRaw
      : 'pending';

  return {
    id,
    userId: typeof payload.userId === 'string' ? payload.userId : undefined,
    assistantId,
    runId: typeof payload.runId === 'string' ? payload.runId : '',
    toolCallId: typeof payload.toolCallId === 'string' ? payload.toolCallId : undefined,
    toolName: typeof payload.toolName === 'string' ? payload.toolName : 'tool',
    arguments: payload.arguments,
    argumentsJson: typeof payload.argumentsJson === 'string' ? payload.argumentsJson : undefined,
    argumentsSha256:
      typeof payload.argumentsSha256 === 'string' ? payload.argumentsSha256 : undefined,
    riskLevel: typeof payload.riskLevel === 'string' ? payload.riskLevel : undefined,
    userSummary:
      typeof payload.userSummary === 'string'
        ? payload.userSummary
        : typeof payload.summary === 'string'
          ? payload.summary
          : undefined,
    summary: typeof payload.summary === 'string' ? payload.summary : undefined,
    reason: typeof payload.reason === 'string' ? payload.reason : undefined,
    status,
    decidedNote: typeof payload.decidedNote === 'string' ? payload.decidedNote : null,
    decidedAt: typeof payload.decidedAt === 'string' ? payload.decidedAt : null,
    expiresAt: typeof payload.expiresAt === 'string' ? payload.expiresAt : null,
    createdAt: typeof payload.createdAt === 'string' ? payload.createdAt : undefined,
    updatedAt: typeof payload.updatedAt === 'string' ? payload.updatedAt : undefined,
  };
}

export function formatApprovalArguments(approval: ToolApproval): string | null {
  if (typeof approval.argumentsJson === 'string' && approval.argumentsJson.trim()) {
    return approval.argumentsJson;
  }
  if (approval.arguments === undefined || approval.arguments === null) return null;
  if (typeof approval.arguments === 'string') {
    return approval.arguments.trim() || null;
  }
  if (typeof approval.arguments === 'object' && Object.keys(approval.arguments as object).length === 0) {
    return null;
  }
  try {
    return JSON.stringify(approval.arguments, null, 2);
  } catch {
    return null;
  }
}

export function formatMessagePreview(msg: Message | null | undefined, translate: typeof t): string {
  if (!msg) return translate('chat.start');
  if (msg.parts?.some((p) => p.type === 'context_boundary')) {
    return translate('chat.start');
  }
  const text = msg.contentText?.trim();
  if (text) return text;
  if (msg.parts?.some((p) => p.type === 'image')) return translate('chat.imagePreview');
  if (msg.parts?.some((p) => p.type === 'file')) return translate('chat.filePreview');
  return translate('chat.newMessage');
}

export type ThinkingStyle = 'fast' | 'balanced' | 'deep';

export function getThinkingStyleOptions(
  translate: typeof t,
): readonly { value: ThinkingStyle; label: string }[] {
  return [
    { value: 'fast', label: translate('thinking.fast') },
    { value: 'balanced', label: translate('thinking.balanced') },
    { value: 'deep', label: translate('thinking.deep') },
  ];
}

export function effortToThinkingStyle(effort?: ReasoningEffort): ThinkingStyle {
  if (effort === 'none' || effort === 'low') return 'fast';
  if (effort === 'high' || effort === 'xhigh' || effort === 'max') return 'deep';
  return 'balanced';
}

export function thinkingStyleToEffort(style: ThinkingStyle): ReasoningEffort {
  if (style === 'fast') return 'low';
  if (style === 'deep') return 'high';
  return 'medium';
}

export type ScheduleFrequency = 'daily' | 'weekly' | 'monthly' | 'interval' | 'once';

export interface SchedulePreset {
  id: string;
  label: string;
  name: string;
  prompt: string;
  frequency: ScheduleFrequency;
  hour: number;
  minute: number;
  weekdays?: number[];
}

export function getSchedulePresets(translate: typeof t): readonly SchedulePreset[] {
  return [
    {
      id: 'morning-brief',
      label: translate('schedule.preset.newsLabel'),
      name: translate('schedule.preset.newsName'),
      prompt: translate('schedule.preset.newsPrompt'),
      frequency: 'daily',
      hour: 8,
      minute: 30,
    },
    {
      id: 'noon-check',
      label: translate('schedule.preset.lunchLabel'),
      name: translate('schedule.preset.lunchName'),
      prompt: translate('schedule.preset.lunchPrompt'),
      frequency: 'weekly',
      hour: 12,
      minute: 0,
      weekdays: [1, 2, 3, 4, 5],
    },
    {
      id: 'night-review',
      label: translate('schedule.preset.reviewLabel'),
      name: translate('schedule.preset.reviewName'),
      prompt: translate('schedule.preset.reviewPrompt'),
      frequency: 'daily',
      hour: 21,
      minute: 0,
    },
  ];
}

export function toDateKey(date: Date): string {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

export function parseDateKey(key?: string | null): Date | null {
  if (!key) return null;
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(key.trim());
  if (!match) return null;
  const parsed = new Date(Number(match[1]), Number(match[2]) - 1, Number(match[3]));
  return Number.isNaN(parsed.getTime()) ? null : parsed;
}

export function formatDayWithWeekday(date: Date, locale = getAppLanguage()): string {
  return formatDate(date, 'withWeekday', date.getFullYear() !== new Date().getFullYear(), locale);
}

export function formatIntervalLabel(minutes: number, translate = t): string {
  const total = Math.max(1, Math.floor(minutes));
  if (total % 60 === 0) {
    return translate('schedule.durationHours', { count: total / 60 });
  }
  if (total > 60) {
    return translate('schedule.durationCombined', {
      hours: Math.floor(total / 60),
      minutes: total % 60,
    });
  }
  return translate('schedule.durationMinutes', { count: total });
}

export function buildCronExpression(
  frequency: Exclude<ScheduleFrequency, 'once' | 'interval'>,
  hour: number,
  minute: number,
  weekdays: number[],
  dayOfMonth: number,
): string {
  const m = Math.max(0, Math.min(59, Math.floor(minute)));
  const h = Math.max(0, Math.min(23, Math.floor(hour)));

  if (frequency === 'daily') {
    return `${m} ${h} * * *`;
  }
  if (frequency === 'weekly') {
    const days = weekdays.length > 0 ? [...new Set(weekdays)].sort((a, b) => a - b) : [1];
    return `${m} ${h} * * ${days.join(',')}`;
  }
  const dom = Math.max(1, Math.min(31, Math.floor(dayOfMonth)));
  return `${m} ${h} ${dom} * *`;
}

export function doesScheduleFireOnDate(sched: AssistantSchedule, date: Date): boolean {
  if (sched.scheduleType === 'interval') return true;
  if (sched.scheduleType === 'once') {
    if (!sched.runAt) return false;
    const target = new Date(sched.runAt);
    if (Number.isNaN(target.getTime())) return false;
    return toDateKey(target) === toDateKey(date);
  }

  const parsed = parseCronToPicker(sched.cronExpr);
  if (parsed.frequency === 'daily') return true;
  if (parsed.frequency === 'weekly') return parsed.weekdays.includes(date.getDay());
  return parsed.dayOfMonth === date.getDate();
}

export function formatScheduleHuman(
  sched: AssistantSchedule,
  translate: typeof t,
  locale: AppLanguage,
): string {
  if (sched.scheduleType === 'interval') {
    return translate('schedule.everyInterval', {
      interval: formatIntervalLabel(sched.intervalMinutes ?? 10, translate),
    });
  }
  if (sched.scheduleType === 'once') {
    if (!sched.runAt) return translate('schedule.once');
    const d = new Date(sched.runAt);
    if (Number.isNaN(d.getTime())) return translate('schedule.once');
    return translate('schedule.onceAt', {
      date: formatDate(d, 'short', false, locale),
      time: formatClockTime(sched.runAt),
    });
  }

  const expr = (sched.cronExpr ?? '').trim();
  const parts = expr.split(/\s+/);
  if (parts.length !== 5) return translate('schedule.recurring');
  const [minRaw, hourRaw, dom, , dow] = parts;
  const minNum = Number(minRaw);
  const hourNum = Number(hourRaw);
  if (Number.isNaN(minNum) || Number.isNaN(hourNum)) return translate('schedule.recurring');
  const hhmm = `${String(hourNum).padStart(2, '0')}:${String(minNum).padStart(2, '0')}`;

  if (dom === '*' && dow === '*') {
    return translate('schedule.everyDay', { time: hhmm });
  }
  if (dom === '*' && dow !== '*') {
    const days = dow
      .split(',')
      .map(Number)
      .filter((day) => Number.isInteger(day) && day >= 0 && day <= 7)
      .map((day) => day % 7);
    return formatWeeklySchedule(days, hhmm, translate, locale);
  }
  if (dom !== '*' && dow === '*') {
    return translate('schedule.everyMonth', { day: dom, time: hhmm });
  }
  return translate('schedule.recurringAt', { time: hhmm });
}

export function parseCronToPicker(expr?: string): {
  frequency: Exclude<ScheduleFrequency, 'once'>;
  hour: number;
  minute: number;
  weekdays: number[];
  dayOfMonth: number;
} {
  const parts = (expr ?? '').trim().split(/\s+/);
  if (parts.length !== 5) {
    return { frequency: 'daily', hour: 9, minute: 0, weekdays: [1, 2, 3, 4, 5], dayOfMonth: 1 };
  }
  const minute = Number.isNaN(Number(parts[0])) ? 0 : Number(parts[0]);
  const hour = Number.isNaN(Number(parts[1])) ? 9 : Number(parts[1]);
  const dom = parts[2];
  const dow = parts[4];

  if (dom !== '*' && !Number.isNaN(Number(dom))) {
    return {
      frequency: 'monthly',
      hour,
      minute,
      weekdays: [1, 2, 3, 4, 5],
      dayOfMonth: Math.max(1, Math.min(31, Number(dom))),
    };
  }
  if (dow !== '*') {
    const days = dow
      .split(',')
      .map((s) => (Number(s) === 7 ? 0 : Number(s)))
      .filter((n) => !Number.isNaN(n) && n >= 0 && n <= 6);
    return {
      frequency: 'weekly',
      hour,
      minute,
      weekdays: days.length > 0 ? days : [1],
      dayOfMonth: 1,
    };
  }
  return { frequency: 'daily', hour, minute, weekdays: [1, 2, 3, 4, 5], dayOfMonth: 1 };
}

const USD_MICROS_PER_DOLLAR = 1_000_000;

export function formatUsdMicros(micros?: number | null): string {
  const n = typeof micros === 'number' && Number.isFinite(micros) ? Math.trunc(micros) : 0;
  const neg = n < 0;
  const abs = Math.abs(n);
  const whole = Math.floor(abs / USD_MICROS_PER_DOLLAR);
  const fracRaw = String(abs % USD_MICROS_PER_DOLLAR).padStart(6, '0');
  let frac = fracRaw.replace(/0+$/, '');
  if (frac.length < 2) {
    frac = frac.padEnd(2, '0');
  }
  const wholeStr = whole.toLocaleString('en-US');
  return `${neg ? '-' : ''}$${wholeStr}.${frac}`;
}

export function formatByteSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 B';
  if (bytes < 1024) return `${Math.round(bytes)} B`;
  const kb = bytes / 1024;
  if (kb < 1024) return `${kb.toFixed(1)} KB`;
  const mb = kb / 1024;
  if (mb < 1024) return `${mb.toFixed(1)} MB`;
  return `${(mb / 1024).toFixed(2)} GB`;
}
