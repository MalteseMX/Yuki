import { useNavigate } from 'react-router';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export function OAuthCallbackPage() {
  const { t } = useAppTranslation();
  const navigate = useNavigate();

  return (
    <main className="yuki-standalone-page relative flex min-h-dvh flex-col items-center justify-center gap-4 bg-[var(--canvas-base)] px-5">
      <div className="yuki-window-drag absolute inset-x-0 top-0 h-[48px]" aria-hidden="true" />
      <p role="alert" className="text-[13.5px] font-medium text-[var(--text-secondary)]">
        {t('auth.oauthFailed')}
      </p>
      <button
        type="button"
        onClick={() => navigate('/login', { replace: true })}
        className="yuki-pressable h-[44px] rounded-[14px] border-0 bg-[var(--accent-fill)] px-6 text-[13.5px] font-semibold text-white"
      >
        {t('auth.backToLogin')}
      </button>
    </main>
  );
}
