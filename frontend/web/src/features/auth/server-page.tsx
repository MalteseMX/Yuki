import { ArrowLeft, CheckCircle2, Globe, Loader2, RefreshCw, RotateCcw } from 'lucide-react';
import { useState } from 'react';
import { useNavigate } from 'react-router';
import {
  getDefaultDisplayApiBaseUrl,
  getDisplayApiBaseUrl,
  normalizeApiBaseUrl,
  saveCustomApiBaseUrl,
  testApiConnection,
} from '@/adapters/api.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { FormField } from '@/components/common/form-field.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Card, CardContent } from '@/components/ui/card.tsx';
import { Input } from '@/components/ui/input.tsx';
import { useAuth } from '@/stores/auth-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

type TestStatus =
  | { kind: 'idle' }
  | { kind: 'testing' }
  | { kind: 'ok'; message: string }
  | { kind: 'error'; message: string };

type ServerAction = 'test' | 'save';

export function ServerConfigPage({ embedded = false }: { embedded?: boolean }) {
  const { t } = useAppTranslation();
  const { user } = useAuth();
  const navigate = useNavigate();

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
      if (embedded) {
        setStatus({ kind: 'ok', message: t('common.save') });
      } else {
        navigate(-1);
      }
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

  const formContent = (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        requestAction('save');
      }}
      className="space-y-4"
      noValidate
    >
      <FormField
        htmlFor="server-url-input"
        label={t('server.address')}
        hint={t('server.defaultAddress', { address: defaultUrl })}
      >
        <div className="relative">
          <Globe
            className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
            strokeWidth={1.75}
            aria-hidden="true"
          />
          <Input
            id="server-url-input"
            type="url"
            autoCapitalize="none"
            autoCorrect="off"
            spellCheck={false}
            placeholder={defaultUrl}
            value={urlInput}
            onChange={(e) => {
              setUrlInput(e.target.value);
              setConfirmedHttpUrl(null);
              if (status.kind !== 'idle') setStatus({ kind: 'idle' });
            }}
            className="pl-9 font-mono text-[13px]"
          />
        </div>
      </FormField>

      {status.kind === 'ok' ? (
        <div className="flex items-center gap-2 rounded-[10px] bg-(--status-success-bg) px-3 py-2 text-[12.5px] font-medium text-(--status-success-fg)">
          <CheckCircle2 className="size-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
          <span>{status.message}</span>
        </div>
      ) : null}

      {status.kind === 'error' ? (
        <p
          role="alert"
          className="rounded-[10px] bg-(--status-danger-bg) px-3 py-2 text-[12.5px] text-(--status-danger-fg)"
        >
          {status.message}
        </p>
      ) : null}

      <div className="flex flex-wrap items-center gap-2 pt-1">
        <Button type="submit" disabled={saving || status.kind === 'testing'}>
          {saving ? <Loader2 className="size-4 animate-spin" aria-hidden="true" /> : null}
          {saving ? t('common.saving') : t('common.save')}
        </Button>

        <Button
          type="button"
          variant="secondary"
          onClick={() => requestAction('test')}
          disabled={saving || status.kind === 'testing'}
        >
          {status.kind === 'testing' ? (
            <Loader2 className="size-4 animate-spin" aria-hidden="true" />
          ) : (
            <RefreshCw className="size-3.5" strokeWidth={1.75} aria-hidden="true" />
          )}
          {status.kind === 'testing' ? t('server.testing') : t('server.test')}
        </Button>

        {isCustomOrModified ? (
          <Button
            type="button"
            variant="ghost"
            onClick={handleResetDefault}
            disabled={saving || status.kind === 'testing'}
            className="text-muted-foreground"
          >
            <RotateCcw className="size-3.5" strokeWidth={1.75} aria-hidden="true" />
            {t('server.restore')}
          </Button>
        ) : null}
      </div>
    </form>
  );

  const confirmModal = (
    <ConfirmDialog
      open={pendingHttp !== null}
      onOpenChange={(open) => {
        if (!open) setPendingHttp(null);
      }}
      title={t('server.insecureTitle')}
      description={t('server.insecureMessage')}
      confirmLabel={t('server.continue')}
      cancelLabel={t('server.editAddress')}
      destructive={false}
      onConfirm={confirmHttp}
    />
  );

  if (embedded) {
    return (
      <>
        <Card>
          <CardContent className="pt-5">{formContent}</CardContent>
        </Card>
        {confirmModal}
      </>
    );
  }

  if (!user) {
    return (
      <main className="relative flex min-h-dvh items-center justify-center bg-(--bg-grouped) px-4 py-12">
        <div className="yuki-window-drag fixed inset-x-0 top-0 h-12" aria-hidden="true" />
        <div className="apple-surface w-full max-w-[440px] rounded-[24px] p-8">
          <div className="mb-6 flex items-center gap-2.5">
            <Button
              type="button"
              variant="ghost"
              size="icon-sm"
              onClick={() => navigate(-1)}
              aria-label={t('common.back')}
              className="-ml-1.5 rounded-full"
            >
              <ArrowLeft className="size-4" strokeWidth={1.75} aria-hidden="true" />
            </Button>
            <h1 className="text-[18px] font-semibold tracking-[-0.015em] text-foreground">
              {t('auth.serverAddress')}
            </h1>
          </div>
          {formContent}
        </div>
        {confirmModal}
      </main>
    );
  }

  return (
    <div className="h-full overflow-y-auto bg-(--bg-grouped)">
      <div className="mx-auto max-w-[640px] space-y-6 px-6 py-7">
        <div className="flex items-center gap-2.5">
          <Button
            type="button"
            variant="ghost"
            size="icon-sm"
            onClick={() => navigate(-1)}
            aria-label={t('common.back')}
            className="-ml-1.5 rounded-full"
          >
            <ArrowLeft className="size-4" strokeWidth={1.75} aria-hidden="true" />
          </Button>
          <h1 className="text-[20px] font-semibold tracking-[-0.015em] text-foreground">
            {t('auth.serverAddress')}
          </h1>
        </div>
        <Card>
          <CardContent className="pt-5">{formContent}</CardContent>
        </Card>
      </div>
      {confirmModal}
    </div>
  );
}
