import { useEffect, useState, type FormEvent } from 'react';
import { Loader2 } from 'lucide-react';
import yukiLogo from '@/assets/logo.svg';
import { Button } from '@/components/ui/button';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { ApiClientError } from '@/lib/api';
import { useAuthStore } from '@/store/authStore';
import { useWorkbenchStore } from '@/store/workbenchStore';

export function AuthDialog() {
  const mode = useWorkbenchStore((s) => s.authDialogMode);
  const openAuthDialog = useWorkbenchStore((s) => s.openAuthDialog);
  const closeAuthDialog = useWorkbenchStore((s) => s.closeAuthDialog);

  const login = useAuthStore((s) => s.login);
  const register = useAuthStore((s) => s.register);

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    setError(null);
  }, [mode]);

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!mode) return;
    setError(null);
    setSubmitting(true);
    try {
      if (mode === 'login') {
        await login(email.trim(), password);
      } else {
        await register(email.trim(), password, displayName.trim() || email.split('@')[0]);
      }
      closeAuthDialog();
      setPassword('');
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : '无法连接服务，请确认 yuki-api 已启动');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Dialog open={mode !== null} onOpenChange={(open) => !open && closeAuthDialog()}>
      <DialogContent className="max-w-[380px]">
        <DialogHeader className="items-center text-center">
          <img src={yukiLogo} alt="Yuki" className="mb-2 h-11 w-11 rounded-xl shadow-xs" />
          <DialogTitle className="text-lg">
            {mode === 'register' ? '免费注册 Yuki' : '登录 Yuki'}
          </DialogTitle>
          <DialogDescription>
            {mode === 'register'
              ? '创建账号，开启长期记忆与持久化工作区'
              : '登录以保存历史对话并访问你的个人工作区'}
          </DialogDescription>
        </DialogHeader>

        <form onSubmit={handleSubmit} className="mt-1 space-y-3">
          {mode === 'register' && (
            <div className="space-y-1.5">
              <label htmlFor="auth-name" className="text-xs font-medium text-muted-foreground">
                昵称
              </label>
              <Input
                id="auth-name"
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                placeholder="你的称呼"
              />
            </div>
          )}

          <div className="space-y-1.5">
            <label htmlFor="auth-email" className="text-xs font-medium text-muted-foreground">
              邮箱
            </label>
            <Input
              id="auth-email"
              type="email"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="you@example.com"
            />
          </div>

          <div className="space-y-1.5">
            <label htmlFor="auth-password" className="text-xs font-medium text-muted-foreground">
              密码
            </label>
            <Input
              id="auth-password"
              type="password"
              required
              minLength={8}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="至少 8 位字符"
            />
          </div>

          {error && (
            <div className="rounded-lg border border-destructive/30 bg-destructive/10 px-3 py-2 text-xs text-destructive">
              {error}
            </div>
          )}

          <Button type="submit" disabled={submitting} className="w-full rounded-full">
            {submitting && <Loader2 className="h-4 w-4 animate-spin" />}
            {mode === 'register' ? '创建账号' : '继续'}
          </Button>
        </form>

        <div className="text-center text-xs text-muted-foreground">
          {mode === 'register' ? (
            <>
              已有账号？{' '}
              <button
                type="button"
                onClick={() => openAuthDialog('login')}
                className="font-medium text-primary hover:underline"
              >
                立即登录
              </button>
            </>
          ) : (
            <>
              还没有账号？{' '}
              <button
                type="button"
                onClick={() => openAuthDialog('register')}
                className="font-medium text-primary hover:underline"
              >
                免费注册
              </button>
            </>
          )}
        </div>
      </DialogContent>
    </Dialog>
  );
}
