import { ApiError } from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router';
import { useAuth } from '@/stores/auth-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export function OAuthCallbackPage() {
  const { t } = useAppTranslation();
  const { completeOAuthExchange } = useAuth();
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const ranRef = useRef(false);
  const code = params.get('code');
  const [exchangeError, setExchangeError] = useState<string | null>(null);

  useEffect(() => {
    if (!code || ranRef.current) return;
    ranRef.current = true;

    completeOAuthExchange(code)
      .then((res) => {
        if (res.mfaRequired) {
          navigate('/login', { replace: true });
        } else {
          navigate('/chats', { replace: true });
        }
      })
      .catch((err) => {
        setExchangeError(err instanceof ApiError ? err.message : t('auth.oauthFailed'));
      });
  }, [code, completeOAuthExchange, navigate, t]);

  const error = !code ? t('auth.oauthFailed') : exchangeError;

  return (
    <main className="yuki-standalone-page relative flex min-h-dvh flex-col items-center justify-center gap-4 bg-[var(--canvas-base)] px-5">
      <div className="yuki-window-drag absolute inset-x-0 top-0 h-[48px]" aria-hidden="true" />
      {error ? (
        <>
          <p role="alert" className="text-[13.5px] font-medium text-[var(--danger)]">
            {error}
          </p>
          <button
            type="button"
            onClick={() => navigate('/login', { replace: true })}
            className="yuki-pressable h-[44px] rounded-[14px] border-0 bg-[var(--accent-fill)] px-6 text-[13.5px] font-semibold text-white"
          >
            {t('auth.backToLogin')}
          </button>
        </>
      ) : (
        <>
          <Loader2 className="size-7 animate-spin text-[var(--accent)]" aria-hidden="true" />
          <p className="text-[13px] text-[var(--text-secondary)]">{t('auth.signingIn')}</p>
        </>
      )}
    </main>
  );
}
