import { InMemoryWebStorage, User, UserManager, WebStorageStateStore } from 'oidc-client-ts';
import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { ApiClient } from './api';
import type { Role } from './types';

const ROLES: Role[] = ['investor', 'issuer', 'verifier', 'admin'];

interface RuntimeConfig {
  oidcAuthority?: string;
  oidcClientId?: string;
  verifiers?: Array<{ id: string; name: string }>;
}

declare global {
  interface Window {
    __CROWDINVEST__?: RuntimeConfig;
  }
}

export function oidcSettings(config: RuntimeConfig | undefined): { authority: string; clientId: string } {
  return {
    authority: config?.oidcAuthority ?? import.meta.env.VITE_OIDC_AUTHORITY ?? 'http://localhost:8180/realms/crowdinvest',
    clientId: config?.oidcClientId ?? import.meta.env.VITE_OIDC_CLIENT_ID ?? 'web-ui',
  };
}

export function createUserManager(): UserManager {
  const settings = oidcSettings(window.__CROWDINVEST__);
  return new UserManager({
    authority: settings.authority,
    client_id: settings.clientId,
    redirect_uri: `${window.location.origin}/`,
    post_logout_redirect_uri: `${window.location.origin}/`,
    response_type: 'code',
    scope: 'openid',
    userStore: new WebStorageStateStore({ store: new InMemoryWebStorage() }),
    automaticSilentRenew: true,
  });
}

export function returnHash(state: unknown): string {
  return typeof state === 'string' && state.startsWith('#/') ? state : '';
}

const SESSION_FLAG = 'crowdinvest.session';

export function rememberSession(active: boolean): void {
  if (active) {
    window.sessionStorage.setItem(SESSION_FLAG, 'active');
  } else {
    window.sessionStorage.removeItem(SESSION_FLAG);
  }
}

export function hasRememberedSession(): boolean {
  return window.sessionStorage.getItem(SESSION_FLAG) === 'active';
}

export function rolesOf(accessToken: string): Role[] {
  try {
    const payload = accessToken.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
    const claims = JSON.parse(atob(payload.padEnd(payload.length + ((4 - (payload.length % 4)) % 4), '=')));
    const roles: unknown = claims?.realm_access?.roles;
    return Array.isArray(roles) ? ROLES.filter((role) => roles.includes(role)) : [];
  } catch {
    return [];
  }
}

export interface Session {
  user: User | null;
  subject: string | null;
  roles: Role[];
  api: ApiClient;
  login: () => Promise<void>;
  logout: () => Promise<void>;
  refresh: () => Promise<void>;
}

const SessionContext = createContext<Session | null>(null);

export function SessionProvider({ manager, children }: { manager: UserManager; children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null);
  const [ready, setReady] = useState(false);

  useEffect(() => {
    const params = new URLSearchParams(window.location.search);
    const finish = (signedIn: User | null) => {
      rememberSession(signedIn !== null);
      setUser(signedIn);
      setReady(true);
    };
    const clean = (hash: string) => window.history.replaceState(null, '', `${window.location.pathname}${hash}`);
    if (params.has('state') && (params.has('code') || params.has('error'))) {
      manager.signinRedirectCallback()
        .then((signedIn) => {
          clean(returnHash(signedIn.state));
          finish(signedIn);
        })
        .catch(() => {
          clean('');
          finish(null);
        });
    } else {
      manager.getUser()
        .then((known) => {
          if (known || !hasRememberedSession()) {
            finish(known);
            return undefined;
          }
          return manager.signinRedirect({ state: window.location.hash, prompt: 'none' });
        })
        .catch(() => finish(null));
    }
    const onLoaded = (loaded: User) => setUser(loaded);
    const onExpired = () => setUser(null);
    manager.events.addUserLoaded(onLoaded);
    manager.events.addAccessTokenExpired(onExpired);
    return () => {
      manager.events.removeUserLoaded(onLoaded);
      manager.events.removeAccessTokenExpired(onExpired);
    };
  }, [manager]);

  const session = useMemo<Session>(() => {
    const token = user && !user.expired ? user.access_token : null;
    return {
      user,
      subject: user?.profile.sub ?? null,
      roles: token ? rolesOf(token) : [],
      api: new ApiClient(() => (user && !user.expired ? user.access_token : null)),
      login: () => manager.signinRedirect({ state: window.location.hash }),
      logout: () => {
        rememberSession(false);
        return manager.signoutRedirect({ id_token_hint: user?.id_token });
      },
      refresh: async () => {
        setUser(await manager.signinSilent().catch(() => null));
      },
    };
  }, [manager, user]);

  if (!ready) {
    return <p className="muted">Завантаження…</p>;
  }
  return <SessionContext.Provider value={session}>{children}</SessionContext.Provider>;
}

export function useSession(): Session {
  const session = useContext(SessionContext);
  if (!session) {
    throw new Error('useSession must be used inside SessionProvider');
  }
  return session;
}

export function SessionContextProvider({ value, children }: { value: Session; children: ReactNode }) {
  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}
