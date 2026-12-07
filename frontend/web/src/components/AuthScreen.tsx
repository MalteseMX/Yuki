import { useState, type FormEvent } from 'react';
import { Loader2 } from 'lucide-react';
import yukiLogo from '@/assets/logo.svg';
import { ApiClientError } from '@/lib/api';
import { useAuthStore } from '@/store/authStore';

export function AuthScreen() {
  const [mode, setMode] = useState<'login' | 'register'>('login');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const login = useAuthStore((s) => s.login);
  const register = useAuthStore((s) => s.register);

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      if (mode === 'login') {
        await login(email.trim(), password);
      } else {
        await register(email.trim(), password, displayName.trim() || email.split('@')[0]);
      }
    } catch (err) {
      if (err instanceof ApiClientError) {
        setError(err.message);
      } else {
        setError('连接服务失败，请确认 yuki-api 已启动');
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="flex min-h-screen items-center justify-center bg-[#0b0c0e] px-4">
      <div className="w-full max-w-[380px] rounded-2xl border border-white/[0.08] bg-[#121418] p-7 shadow-2xl shadow-black/60">
        <div className="mb-6 flex flex-col items-center text-center">
          <img
            src={yukiLogo}
            alt="Yuki"
            className="mb-3 h-12 w-12 rounded-xl shadow-md shadow-sky-500/20"
          />
          <h1 className="text-lg font-semibold tracking-tight text-white">Yuki Workspace</h1>
          <p className="mt-1 text-xs text-zinc-400">
            {mode === 'login' ? '登录你的个人 AI 工作台' : '创建账号并开启持久化工作区'}
          </p>
        </div>

        <form onSubmit={handleSubmit} className="space-y-3.5">
          {mode === 'register' && (
            <div>
              <label className="mb-1 block text-xs text-zinc-400">昵称</label>
              <input
                type="text"
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                placeholder="Maxwell"
                className="w-full rounded-xl border border-white/[0.09] bg-[#0d0f12] px-3.5 py-2.5 text-sm text-white placeholder-zinc-500 outline-none transition focus:border-sky-400/70"
              />
            </div>
          )}

          <div>
            <label className="mb-1 block text-xs text-zinc-400">邮箱</label>
            <input
              type="email"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="you@example.com"
              className="w-full rounded-xl border border-white/[0.09] bg-[#0d0f12] px-3.5 py-2.5 text-sm text-white placeholder-zinc-500 outline-none transition focus:border-sky-400/70"
            />
          </div>

          <div>
            <label className="mb-1 block text-xs text-zinc-400">密码</label>
            <input
              type="password"
              required
              minLength={8}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="至少 8 位字符"
              className="w-full rounded-xl border border-white/[0.09] bg-[#0d0f12] px-3.5 py-2.5 text-sm text-white placeholder-zinc-500 outline-none transition focus:border-sky-400/70"
            />
          </div>

          {error && (
            <div className="rounded-lg border border-red-500/30 bg-red-500/10 px-3 py-2 text-xs text-red-300">
              {error}
            </div>
          )}

          <button
            type="submit"
            disabled={submitting}
            className="mt-1 flex w-full items-center justify-center gap-2 rounded-xl bg-sky-500 px-4 py-2.5 text-sm font-medium text-slate-950 transition hover:bg-sky-400 disabled:cursor-not-allowed disabled:opacity-50"
          >
            {submitting && <Loader2 className="h-4 w-4 animate-spin" />}
            {mode === 'login' ? '登录' : '注册并进入'}
          </button>
        </form>

        <div className="mt-5 text-center text-xs text-zinc-400">
          {mode === 'login' ? (
            <>
              还没有账号？{' '}
              <button
                type="button"
                onClick={() => {
                  setMode('register');
                  setError(null);
                }}
                className="text-sky-400 transition hover:text-sky-300"
              >
                立即注册
              </button>
            </>
          ) : (
            <>
              已有账号？{' '}
              <button
                type="button"
                onClick={() => {
                  setMode('login');
                  setError(null);
                }}
                className="text-sky-400 transition hover:text-sky-300"
              >
                返回登录
              </button>
            </>
          )}
        </div>
      </div>
    </div>
  );
}
