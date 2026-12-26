import { cleanup, render, screen, waitFor } from '@testing-library/react';
import type { User } from 'oidc-client-ts';
import { afterEach, describe, expect, it } from 'vitest';
import { App } from '../App';
import { ApiClient } from '../lib/api';
import { SessionContextProvider, type Session } from '../lib/auth';
import { CampaignsPage } from '../pages/CampaignsPage';

afterEach(cleanup);

function session(overrides: Partial<Session>, fetcher?: typeof fetch): Session {
  return {
    user: null,
    subject: null,
    roles: [],
    api: new ApiClient(() => 'token', fetcher),
    login: async () => undefined,
    logout: async () => undefined,
    refresh: async () => undefined,
    ...overrides,
  };
}

describe('Web UI screens', () => {
  it('asks an anonymous visitor to sign in through Keycloak', () => {
    render(
      <SessionContextProvider value={session({})}>
        <App />
      </SessionContextProvider>,
    );
    expect(screen.getByRole('button', { name: 'Увійти через Keycloak' })).toBeTruthy();
  });

  it('shows only the menu items of the user roles', () => {
    const user = { profile: { sub: 'u', preferred_username: 'investor' }, access_token: 't', expired: false } as unknown as User;
    window.location.hash = '#/unknown';
    render(
      <SessionContextProvider value={session({ user, subject: 'u', roles: ['investor'] })}>
        <App />
      </SessionContextProvider>,
    );
    expect(screen.getByText('Мої інвестиції')).toBeTruthy();
    expect(screen.queryByText('Верифікатор')).toBeNull();
    expect(screen.queryByText('Адміністратор')).toBeNull();
  });

  it('lists fundraising campaigns with amounts in hryvnias', async () => {
    const urls: string[] = [];
    const fetcher: typeof fetch = async (input) => {
      urls.push(String(input));
      return new Response(
        JSON.stringify({
          items: [
            {
              id: '0195f0a0-0000-7000-8000-000000000009',
              title: 'Пекарня',
              contractType: 'REVENUE_SHARE',
              status: 'FUNDRAISING',
              targetAmountMinor: 100000000,
              sharePriceMinor: 50000,
              raisedMinor: 2500000,
              fundingDeadline: '2027-06-01T00:00:00Z',
              issuerUserId: 'x',
              createdAt: '2027-02-01T00:00:00Z',
            },
          ],
        }),
        { status: 200 },
      );
    };
    render(
      <SessionContextProvider value={session({ roles: ['investor'] }, fetcher)}>
        <CampaignsPage />
      </SessionContextProvider>,
    );
    await waitFor(() => expect(screen.getByText('Пекарня')).toBeTruthy());
    expect(screen.getByText('25 000,00 грн')).toBeTruthy();
    expect(urls[0]).toBe('/api/v1/campaigns?status=FUNDRAISING');
  });
});
