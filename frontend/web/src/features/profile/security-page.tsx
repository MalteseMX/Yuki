import { ApiError, type UserSessionItem } from '@yuki/core';
import { Globe, KeyRound, Loader2, Mail, Smartphone, Trash2 } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { FormField } from '@/components/common/form-field.tsx';
import { StatusBadge } from '@/components/common/status-badge.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card.tsx';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog.tsx';
import { Input } from '@/components/ui/input.tsx';
import { WorkspaceTopBar } from '@/layouts/workspace-topbar.tsx';
import { useAuth } from '@/stores/auth-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

interface SecurityPageProps {
  embedded?: boolean;
}

export function SecurityPage({ embedded = false }: SecurityPageProps) {
  const { t, locale } = useAppTranslation();
  const navigate = useNavigate();
  const { user, refreshUser, deleteAccount } = useAuth();

  const [loading, setLoading] = useState(true);
  const [sessions, setSessions] = useState<UserSessionItem[]>([]);

  const [pwdOpen, setPwdOpen] = useState(false);
  const [currentPwd, setCurrentPwd] = useState('');
  const [newPwd, setNewPwd] = useState('');
  const [confirmPwd, setConfirmPwd] = useState('');
  const [pwdError, setPwdError] = useState('');
  const [pwdBusy, setPwdBusy] = useState(false);

  const [kickSession, setKickSession] = useState<UserSessionItem | null>(null);
  const [kickOthersOpen, setKickOthersOpen] = useState(false);
  const [sessionBusy, setSessionBusy] = useState(false);

  const [deleteOpen, setDeleteOpen] = useState(false);
  const [deletePwd, setDeletePwd] = useState('');
  const [deleteConfirmText, setDeleteConfirmText] = useState('');
  const [deleteError, setDeleteError] = useState('');
  const [deleteBusy, setDeleteBusy] = useState(false);

  const loadData = useCallback(async () => {
    try {
      const [sessRes] = await Promise.all([yukiApi.listSessions(), refreshUser()]);
      setSessions(sessRes.items ?? []);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('error.requestFailed'));
    } finally {
      setLoading(false);
    }
  }, [refreshUser, t]);

  useEffect(() => {
    let active = true;
    Promise.all([yukiApi.listSessions(), refreshUser()])
      .then(([sessRes]) => {
        if (!active) return;
        setSessions(sessRes.items ?? []);
      })
      .catch((err) => {
        if (active) toast.error(err instanceof ApiError ? err.message : t('error.requestFailed'));
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [refreshUser, t]);

  const handleChangePassword = async () => {
    if (newPwd.length < 8) {
      setPwdError(t('error.passwordLength'));
      return;
    }
    if (newPwd !== confirmPwd) {
      setPwdError(t('security.passwordMismatch'));
      return;
    }
    setPwdError('');
    setPwdBusy(true);
    try {
      await yukiApi.changePassword(currentPwd, newPwd);
      setPwdOpen(false);
      setCurrentPwd('');
      setNewPwd('');
      setConfirmPwd('');
      await refreshUser();
      toast.success(t('security.passwordChanged'));
    } catch (err) {
      setPwdError(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setPwdBusy(false);
    }
  };

  const handleKickSession = async () => {
    if (!kickSession) return;
    setSessionBusy(true);
    try {
      await yukiApi.revokeSession(kickSession.id);
      setKickSession(null);
      await loadData();
      toast.success(t('security.sessionRevoked'));
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setSessionBusy(false);
    }
  };

  const handleKickOtherSessions = async () => {
    setSessionBusy(true);
    try {
      await yukiApi.revokeOtherSessions();
      setKickOthersOpen(false);
      await loadData();
      toast.success(t('security.otherSessionsRevoked'));
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setSessionBusy(false);
    }
  };

  const handleDeleteAccount = async () => {
    if (deleteConfirmText.trim() !== 'DELETE') {
      setDeleteError(t('security.deleteTypeConfirm'));
      return;
    }
    setDeleteError('');
    setDeleteBusy(true);
    try {
      await deleteAccount({
        password: deletePwd || undefined,
        confirmation: 'DELETE',
      });
      setDeleteOpen(false);
      navigate('/login', { replace: true });
    } catch (err) {
      setDeleteError(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setDeleteBusy(false);
    }
  };

  const otherSessionsCount = sessions.filter((s) => !s.isCurrent).length;

  const formatTime = (iso: string) => {
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) return iso;
    return d.toLocaleString(locale, {
      month: 'short',
      day: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
    });
  };

  const body = loading ? (
    <div className="flex justify-center py-14">
      <Loader2 className="size-6 animate-spin text-(--accent)" />
    </div>
  ) : (
    <div className="space-y-5">
      {/* Credentials */}
      <Card>
        <CardHeader>
          <CardTitle>{t('security.title')}</CardTitle>
        </CardHeader>
        <CardContent className="divide-y divide-(--border-subtle) p-0">
          <div className="flex items-center justify-between gap-4 px-5 py-3.5">
            <div className="flex min-w-0 items-center gap-3">
              <span className="flex size-8 shrink-0 items-center justify-center rounded-lg bg-(--accent-soft) text-(--accent)">
                <Mail className="size-4" />
              </span>
              <div className="min-w-0">
                <p className="text-[13.5px] font-medium text-foreground">{t('auth.email')}</p>
                <p className="truncate text-[12px] text-muted-foreground">{user?.email || '—'}</p>
              </div>
            </div>
          </div>

          <div className="flex items-center justify-between gap-4 px-5 py-3.5">
            <div className="flex min-w-0 items-center gap-3">
              <span className="flex size-8 shrink-0 items-center justify-center rounded-lg bg-(--status-warning-bg) text-(--status-warning-fg)">
                <KeyRound className="size-4" />
              </span>
              <p className="text-[13.5px] font-medium text-foreground">
                {t('security.changePassword')}
              </p>
            </div>
            <Button
              type="button"
              size="sm"
              variant="outline"
              onClick={() => {
                setCurrentPwd('');
                setNewPwd('');
                setConfirmPwd('');
                setPwdError('');
                setPwdOpen(true);
              }}
            >
              {t('security.changePassword')}
            </Button>
          </div>
        </CardContent>
      </Card>

      {/* Active Sessions */}
      <Card>
        <CardHeader className="flex flex-row items-center justify-between gap-3">
          <CardTitle>{t('security.sessions')}</CardTitle>
          {otherSessionsCount > 0 ? (
            <Button
              type="button"
              size="xs"
              variant="destructive"
              onClick={() => setKickOthersOpen(true)}
            >
              {t('security.revokeOtherSessions')}
            </Button>
          ) : null}
        </CardHeader>
        <CardContent className="divide-y divide-(--border-subtle) p-0">
          {sessions.map((s) => (
            <div key={s.id} className="flex items-center justify-between gap-3 px-5 py-3.5">
              <div className="flex min-w-0 items-center gap-3">
                <span className="flex size-8 shrink-0 items-center justify-center rounded-lg bg-(--fill-2) text-muted-foreground">
                  {s.platform === 'web' ? (
                    <Globe className="size-4" />
                  ) : (
                    <Smartphone className="size-4" />
                  )}
                </span>
                <div className="min-w-0">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="truncate text-[13.5px] font-medium text-foreground">
                      {s.deviceName || s.platform}
                    </span>
                    {s.isCurrent ? (
                      <StatusBadge label={t('security.currentDevice')} tone="info" />
                    ) : null}
                  </div>
                  <p className="tabular-nums text-[12px] text-muted-foreground">
                    {s.platform} · {formatTime(s.lastSeenAt)}
                  </p>
                </div>
              </div>
              {!s.isCurrent ? (
                <Button
                  type="button"
                  size="xs"
                  variant="destructive"
                  onClick={() => setKickSession(s)}
                >
                  {t('security.kickDevice')}
                </Button>
              ) : null}
            </div>
          ))}
        </CardContent>
      </Card>

      {/* Danger Zone */}
      <Card>
        <CardContent className="flex items-center justify-between gap-4 py-4">
          <div className="min-w-0">
            <p className="text-[13.5px] font-medium text-foreground">
              {t('security.deleteAccount')}
            </p>
            <p className="text-[12px] text-muted-foreground">
              {t('security.deleteAccountWarning')}
            </p>
          </div>
          <Button
            type="button"
            size="sm"
            variant="destructive"
            onClick={() => {
              setDeletePwd('');
              setDeleteConfirmText('');
              setDeleteError('');
              setDeleteOpen(true);
            }}
          >
            <Trash2 className="size-3.5" />
            {t('security.deleteAccount')}
          </Button>
        </CardContent>
      </Card>

      {/* Change Password Dialog */}
      <Dialog open={pwdOpen} onOpenChange={(open) => !pwdBusy && setPwdOpen(open)}>
        <DialogContent className="max-w-md">
          <DialogHeader>
            <DialogTitle>{t('security.changePassword')}</DialogTitle>
          </DialogHeader>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void handleChangePassword();
            }}
            className="space-y-4"
          >
            {user?.hasPassword !== false ? (
              <FormField htmlFor="sec-cur-pwd" label={t('security.currentPassword')} required>
                <Input
                  id="sec-cur-pwd"
                  type="password"
                  autoComplete="current-password"
                  value={currentPwd}
                  onChange={(e) => setCurrentPwd(e.target.value)}
                />
              </FormField>
            ) : null}
            <FormField htmlFor="sec-new-pwd" label={t('security.newPassword')} required>
              <Input
                id="sec-new-pwd"
                type="password"
                autoComplete="new-password"
                placeholder={t('auth.passwordHint')}
                value={newPwd}
                onChange={(e) => setNewPwd(e.target.value)}
              />
            </FormField>
            <FormField htmlFor="sec-confirm-pwd" label={t('security.confirmPassword')} required>
              <Input
                id="sec-confirm-pwd"
                type="password"
                autoComplete="new-password"
                placeholder={t('auth.passwordHint')}
                value={confirmPwd}
                onChange={(e) => setConfirmPwd(e.target.value)}
              />
            </FormField>
            {pwdError ? (
              <p role="alert" className="text-[12px] font-medium text-(--status-danger-fg)">
                {pwdError}
              </p>
            ) : null}
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setPwdOpen(false)}>
                {t('common.cancel')}
              </Button>
              <Button type="submit" disabled={pwdBusy}>
                {pwdBusy ? t('common.saving') : t('common.save')}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      {/* Delete Account Dialog */}
      <Dialog open={deleteOpen} onOpenChange={(open) => !deleteBusy && setDeleteOpen(open)}>
        <DialogContent className="max-w-md">
          <DialogHeader>
            <DialogTitle className="text-(--status-danger-fg)">
              {t('security.deleteAccount')}
            </DialogTitle>
            <DialogDescription>{t('security.deleteAccountWarning')}</DialogDescription>
          </DialogHeader>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void handleDeleteAccount();
            }}
            className="space-y-4"
          >
            {user?.hasPassword !== false ? (
              <FormField htmlFor="del-pwd" label={t('auth.password')} required>
                <Input
                  id="del-pwd"
                  type="password"
                  autoComplete="current-password"
                  value={deletePwd}
                  onChange={(e) => setDeletePwd(e.target.value)}
                />
              </FormField>
            ) : null}
            <FormField htmlFor="del-confirm" label={t('security.deleteTypeConfirm')} required>
              <Input
                id="del-confirm"
                placeholder="DELETE"
                value={deleteConfirmText}
                onChange={(e) => setDeleteConfirmText(e.target.value)}
              />
            </FormField>
            {deleteError ? (
              <p role="alert" className="text-[12px] font-medium text-(--status-danger-fg)">
                {deleteError}
              </p>
            ) : null}
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setDeleteOpen(false)}>
                {t('common.cancel')}
              </Button>
              <Button type="submit" variant="destructive" disabled={deleteBusy}>
                {deleteBusy ? t('error.processing') : t('security.deleteAccount')}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      <ConfirmDialog
        open={kickSession !== null}
        onOpenChange={(open) => {
          if (!open) setKickSession(null);
        }}
        title={t('security.kickDevice')}
        description={t('security.kickDeviceMessage', {
          device: kickSession?.deviceName || kickSession?.platform || '',
        })}
        confirmLabel={t('security.kickDevice')}
        cancelLabel={t('common.cancel')}
        loading={sessionBusy}
        onConfirm={handleKickSession}
      />

      <ConfirmDialog
        open={kickOthersOpen}
        onOpenChange={setKickOthersOpen}
        title={t('security.revokeOtherSessions')}
        description={t('security.revokeOtherSessionsMessage')}
        confirmLabel={t('security.revokeOtherSessions')}
        cancelLabel={t('common.cancel')}
        loading={sessionBusy}
        onConfirm={handleKickOtherSessions}
      />
    </div>
  );

  if (embedded) return body;

  return (
    <div className="flex h-full flex-col bg-(--bg-grouped)">
      <WorkspaceTopBar title={t('security.title')} onBack={() => navigate(-1)} />
      <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto w-full max-w-2xl">{body}</div>
      </div>
    </div>
  );
}
