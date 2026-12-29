import { Radii } from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useState } from 'react';
import { useNavigate } from 'react-router';
import {
  getDefaultDisplayApiBaseUrl,
  getDisplayApiBaseUrl,
  normalizeApiBaseUrl,
  saveCustomApiBaseUrl,
  testApiConnection,
} from '@/adapters/api.ts';
import { GlassConfirmModal } from '@/components/glass/glass-modal.tsx';
import {
  BentoCard,
  FloatingNavCircle,
  FloatingTopBar,
} from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { GroupedInputRow } from '@/components/ui/glass-input.tsx';
import { useSplitShell } from '@/layouts/shell-utils.ts';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

type TestStatus =
  | { kind: 'idle' }
  | { kind: 'testing' }
  | { kind: 'ok'; message: string }
  | { kind: 'error'; message: string };

type ServerAction = 'test' | 'save';

/**
 * 1:1 Web mirror of App's /(auth)/server.tsx — custom backend API URL config,
 * live /healthz latency probe, HTTP confirmation, and restore-default.
 */
export function ServerConfigPage() {
  const { t } = useAppTranslation();
  const navigate = useNavigate();
  const splitShell = useSplitShell();

  const defaultUrl = getDefaultDisplayApiBaseUrl();
  const [urlInput, setUrlInput] = useState(() => getDisplayApiBaseUrl());
  const [status, setStatus] = useState<TestStatus>({ kind: 'idle' });
  const [saving, setSaving] = useState(false);
  const [confirmedHttpUrl, setConfirmedHttpUrl] = useState<string | null>(null);
  const [pendingHttp, setPendingHttp] = useState<{ action: ServerAction; url: string } | null>(
    null,
  );

  const isCustomOrModified = urlInput.trim().replace(/\/+$/, '') !== defaultUrl;

  const testConnection = async (url: string) => {
    setStatus({ kind: 'testing' });
    const result = await testApiConnection(url);
    if (result.ok) {
      setUrlInput(result.url);
      setStatus({ kind: 'ok', message: t('server.connected', { latency: result.latencyMs }) });
    } else {
      setStatus({ kind: 'error', message: result.error });
    }
  };

  const saveAddress = (url: string) => {
    setSaving(true);
    try {
      saveCustomApiBaseUrl(url);
      navigate(-1);
    } catch (err) {
      setStatus({
        kind: 'error',
        message: err instanceof Error ? err.message : t('server.saveFailed'),
      });
    } finally {
      setSaving(false);
    }
  };

  const runAction = (action: ServerAction, url: string) => {
    if (action === 'save') {
      saveAddress(url);
    } else {
      void testConnection(url);
    }
  };

  const requestAction = (action: ServerAction) => {
    if (saving || status.kind === 'testing' || pendingHttp) return;
    const normalized = normalizeApiBaseUrl(urlInput);
    if (!normalized.ok) {
      setStatus({ kind: 'error', message: normalized.error });
      return;
    }
    if (
      normalized.url.startsWith('http://') &&
      normalized.url !== defaultUrl &&
      normalized.url !== confirmedHttpUrl
    ) {
      setPendingHttp({ action, url: normalized.url });
      return;
    }
    runAction(action, normalized.url);
  };

  const confirmHttp = () => {
    if (!pendingHttp) return;
    const next = pendingHttp;
    setConfirmedHttpUrl(next.url);
    setPendingHttp(null);
    runAction(next.action, next.url);
  };

  const handleResetDefault = () => {
    setSaving(true);
    try {
      const next = saveCustomApiBaseUrl(null);
      setUrlInput(next);
      setConfirmedHttpUrl(null);
      setStatus({ kind: 'ok', message: t('server.restored') });
    } finally {
      setSaving(false);
    }
  };

  return (
    <div
      className={
        splitShell?.isRegular
          ? 'relative flex min-h-full flex-col bg-[var(--canvas-base)]'
          : 'yuki-standalone-page relative flex min-h-full flex-col bg-[var(--canvas-base)]'
      }
    >
      <FloatingTopBar
        left={
          <FloatingNavCircle onClick={() => navigate(-1)} ariaLabel={t('common.back')} size={44}>
            <AppIcon name="back" size={20} color="var(--text-primary)" />
          </FloatingNavCircle>
        }
        center={t('auth.serverAddress')}
      />

      <div className="yuki-scroll yuki-scroll-with-topbar flex-1 overflow-y-auto px-5 pt-[calc(64px+env(safe-area-inset-top,0px))] pb-8">
        <form
          onSubmit={(e) => {
            e.preventDefault();
            requestAction('save');
          }}
          className="mx-auto flex w-full max-w-[360px] flex-col gap-3"
        >
          <BentoCard padding={0} radius={Radii.card}>
            <GroupedInputRow
              label={t('server.address')}
              icon="globe"
              type="url"
              placeholder={defaultUrl}
              autoCapitalize="none"
              autoCorrect="off"
              value={urlInput}
              onChangeText={(text) => {
                setUrlInput(text);
                setConfirmedHttpUrl(null);
                if (status.kind !== 'idle') setStatus({ kind: 'idle' });
              }}
              onSubmitEditing={() => requestAction('save')}
              isLast
            />
          </BentoCard>

          <p className="px-1.5 text-[11.5px] text-[var(--text-tertiary)]">
            {t('server.defaultAddress', { address: defaultUrl })}
          </p>

          {status.kind === 'ok' ? (
            <div className="flex items-center justify-center gap-1.5 pt-0.5 text-[12.5px] font-medium text-[var(--success)]">
              <AppIcon name="check" size={16} color="var(--success)" />
              <span>{status.message}</span>
            </div>
          ) : null}

          {status.kind === 'error' ? (
            <p className="pt-0.5 text-center text-[12.5px] text-[var(--danger)]">
              {status.message}
            </p>
          ) : null}

          <div className="mt-2 flex flex-col gap-2.5">
            <button
              type="submit"
              disabled={saving || status.kind === 'testing'}
              className="yuki-pressable flex h-[42px] w-full items-center justify-center border-0 text-[14px] font-semibold text-white disabled:opacity-50"
              style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
            >
              {saving ? t('common.saving') : t('common.save')}
            </button>

            <button
              type="button"
              onClick={() => requestAction('test')}
              disabled={saving || status.kind === 'testing'}
              className="yuki-pressable flex h-[40px] w-full items-center justify-center gap-2 border-0 bg-[var(--card-surface)] text-[13.5px] font-semibold text-[var(--accent)] disabled:opacity-50"
              style={{ borderRadius: Radii.control }}
            >
              {status.kind === 'testing' ? (
                <Loader2 className="size-[17px] animate-spin" aria-hidden="true" />
              ) : (
                <AppIcon name="refresh" size={17} color="var(--accent)" />
              )}
              <span>{status.kind === 'testing' ? t('server.testing') : t('server.test')}</span>
            </button>

            {isCustomOrModified ? (
              <button
                type="button"
                onClick={handleResetDefault}
                disabled={saving || status.kind === 'testing'}
                className="yuki-pressable self-center bg-transparent border-0 px-3.5 py-2 text-[13px] font-medium text-[var(--text-secondary)]"
              >
                {t('server.restore')}
              </button>
            ) : null}
          </div>
        </form>
      </div>

      <GlassConfirmModal
        visible={pendingHttp !== null}
        title={t('server.insecureTitle')}
        message={t('server.insecureMessage')}
        confirmText={t('server.continue')}
        cancelText={t('server.editAddress')}
        danger={false}
        onConfirm={confirmHttp}
        onCancel={() => setPendingHttp(null)}
      />
    </div>
  );
}
