import { Toaster } from 'sonner';
import { useAppTheme } from '@/stores/theme-context.tsx';

export function ThemedToaster() {
  const { mode } = useAppTheme();
  return <Toaster theme={mode} position="top-center" richColors closeButton={false} />;
}
