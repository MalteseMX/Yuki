import { translate as t } from '../i18n/index.ts';

export interface BackendErrorBody {
  code?: string;
  error?: string;
}

export function translateClientError(status: number, body?: BackendErrorBody | null): string {
  const code = (body?.code ?? '').toLowerCase();
  const raw = (body?.error ?? '').toLowerCase();

  if (
    code === 'insufficient_credits' ||
    status === 402 ||
    raw.includes('insufficient_credits') ||
    raw.includes('insufficient credits')
  ) {
    return t('error.insufficientCredits');
  }
  if (
    code === 'credit_account_frozen' ||
    raw.includes('credit account is frozen') ||
    raw.includes('credit_account_frozen')
  ) {
    return t('error.creditFrozen');
  }
  if (raw.includes('suspended')) {
    return t('error.accountUnavailable');
  }
  if (raw.includes('password must be at least')) {
    return t('error.passwordLength');
  }
  if (raw.includes('valid email')) {
    return t('error.email');
  }
  if (raw.includes('username must be')) {
    return t('error.usernameLength');
  }
  if (raw.includes('duplicate') || raw.includes('already exists') || raw.includes('unique')) {
    return t('error.accountExists');
  }
  if (raw.includes('future run_at')) {
    return t('error.reminderPast');
  }
  if (raw.includes('name and endpoint')) {
    return t('error.nameAndServer');
  }

  if (status === 401) return t('error.unauthorized');
  if (status === 403) return t('error.forbidden');
  if (status === 404) return t('error.notFound');
  if (status === 409) return t('error.conflict');
  if (status === 413) return t('error.payloadTooLarge');
  if (status === 429) return t('error.rateLimited');
  if (status >= 500) return t('error.serverBusy');

  return t('error.requestFailed');
}
