import { formatUsdMicros } from '@/lib/formatters/chat';

export function getCurrentYearMonth(): string {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`;
}

export function shiftYearMonth(ym: string, deltaMonths: number): string {
  const [yStr, mStr] = ym.split('-');
  const d = new Date(Number(yStr), Number(mStr) - 1 + deltaMonths, 1);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
}

export function formatMonthLabel(ym: string, locale: string): string {
  const [yStr, mStr] = ym.split('-');
  const year = Number(yStr);
  const month = Number(mStr);
  if (!Number.isFinite(year) || !Number.isFinite(month)) return ym;
  if (locale.startsWith('zh') || locale.startsWith('ja')) {
    return `${year}年${month}月`;
  }
  try {
    return new Intl.DateTimeFormat(locale, { year: 'numeric', month: 'short' }).format(
      new Date(year, month - 1, 1),
    );
  } catch {
    return ym;
  }
}

export function formatDayShort(dateStr: string, locale: string): string {
  const [yStr, mStr, dStr] = dateStr.split('-');
  const y = Number(yStr);
  const m = Number(mStr);
  const d = Number(dStr);
  if (!Number.isFinite(y) || !Number.isFinite(m) || !Number.isFinite(d)) return dateStr;
  if (locale.startsWith('zh') || locale.startsWith('ja')) {
    return `${m}月${d}日`;
  }
  try {
    return new Intl.DateTimeFormat(locale, { month: 'short', day: 'numeric' }).format(
      new Date(y, m - 1, d),
    );
  } catch {
    return dateStr;
  }
}

export function formatCompactTokens(tokens: number): string {
  if (!Number.isFinite(tokens) || tokens <= 0) return '0';
  if (tokens >= 1_000_000_000) return `${(tokens / 1_000_000_000).toFixed(2)}B`;
  if (tokens >= 1_000_000) return `${(tokens / 1_000_000).toFixed(2)}M`;
  if (tokens >= 1_000) return `${(tokens / 1_000).toFixed(1)}K`;
  return String(Math.round(tokens));
}

export function formatExactInt(n: number, locale: string): string {
  try {
    return new Intl.NumberFormat(locale).format(Math.round(n));
  } catch {
    return String(Math.round(n));
  }
}

export function formatLedgerTimestamp(iso: string, locale: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  try {
    return new Intl.DateTimeFormat(locale, {
      month: 'numeric',
      day: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
      hour12: false,
    }).format(d);
  } catch {
    return iso.slice(5, 16).replace('T', ' ');
  }
}

export function formatFullTimestamp(iso: string, locale: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  try {
    return new Intl.DateTimeFormat(locale, {
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
      hour12: false,
    }).format(d);
  } catch {
    return iso;
  }
}

export function formatSignedUsdMicros(deltaMicros: number): string {
  const sign = deltaMicros > 0 ? '+' : deltaMicros < 0 ? '-' : '';
  return `${sign}${formatUsdMicros(Math.abs(deltaMicros))}`;
}
