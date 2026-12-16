import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { ApiError } from '../api/client';
import { useSession } from '../auth/session';

function ssoError(t: TFunction, reason: string): string {
  switch (reason) {
    case 'denied':
      return t('auth.ssoDenied');
    case 'refused':
      return t('auth.ssoRefused');
    case 'expired':
      return t('auth.ssoExpired');
    default:
      return t('auth.ssoFailed');
  }
}

export function LoginPage() {
  const { t } = useTranslation();
  const { session, login, api } = useSession();
  const qc = useQueryClient();
  const navigate = useNavigate();
  const location = useLocation();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const from = (location.state as { from?: string } | null)?.from ?? '/';

  const methods = useQuery({
    queryKey: ['auth-methods'],
    queryFn: () => api.json<{ oidc?: { name: string } }>('/api/v1/auth/methods', { auth: false }),
    enabled: !session,
    retry: false,
  });
  const params = new URLSearchParams(location.search);
  const returned = params.get('sso') === '1';
  const refused = params.get('sso_error');
  const exchanged = useRef(false);
  useEffect(() => {
    if (!returned || exchanged.current) return;
    exchanged.current = true; // le cookie ne sert qu'une fois
    api.ssoSession().then(
      () => qc.invalidateQueries(),
      () => navigate('/login?sso_error=expired', { replace: true }),
    );
  }, [returned, api, qc, navigate]);

  if (session) return <Navigate to={from} replace />;

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await login(username, password);
      navigate(from, { replace: true });
    } catch (err) {
      setError(err instanceof ApiError && err.status === 401 ? t('auth.invalid') : (err as Error).message);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="login">
      <form className="card stack" onSubmit={submit}>
        <h1>{t('auth.title')}</h1>
        <label>
          {t('auth.username')}
          <input name="username" autoComplete="username" value={username} onChange={(e) => setUsername(e.target.value)} required />
        </label>
        <label>
          {t('auth.password')}
          <input
            name="password"
            type="password"
            autoComplete="current-password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            required
          />
        </label>
        {error && <p className="error" role="alert">{error}</p>}
        <button className="primary" type="submit" disabled={busy}>
          {t('auth.submit')}
        </button>
        {refused && !error && <p className="error" role="alert">{ssoError(t, refused)}</p>}
        {methods.data?.oidc && (
          <a className="button" href="/api/v1/auth/oidc/start">
            {t('auth.ssoWith', { name: methods.data.oidc.name })}
          </a>
        )}
      </form>
    </div>
  );
}
