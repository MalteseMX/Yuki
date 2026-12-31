import { useNavigate } from 'react-router';
import { Button } from '@/components/ui/button.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export function OAuthCallbackPage() {
  const { t } = useAppTranslation();
  const navigate = useNavigate();

  return (
    <main className="relative flex min-h-dvh flex-col items-center justify-center gap-4 bg-(--bg-grouped) px-5">
      <div className="yuki-window-drag absolute inset-x-0 top-0 h-13" aria-hidden="true" />
      <p role="alert" className="text-[13.5px] font-medium text-muted-foreground">
        {t('auth.oauthFailed')}
      </p>
      <Button type="button" onClick={() => navigate('/login', { replace: true })}>
        {t('auth.backToLogin')}
      </Button>
    </main>
  );
}
