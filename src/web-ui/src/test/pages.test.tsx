import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import type { User } from 'oidc-client-ts';
import type { ReactNode } from 'react';
import { afterEach, describe, expect, it } from 'vitest';
import { App } from '../App';
import { ApiClient } from '../lib/api';
import { SessionContextProvider, type Session } from '../lib/auth';
import type { Role } from '../lib/types';
import { AdminPage } from '../pages/AdminPage';
import { CampaignPage } from '../pages/CampaignPage';
import { CampaignsPage } from '../pages/CampaignsPage';
import { IssuerPage } from '../pages/IssuerPage';
import { PortfolioPage } from '../pages/PortfolioPage';
import { RiskProfilePage } from '../pages/RiskProfilePage';
import { VerifierPage } from '../pages/VerifierPage';

afterEach(cleanup);

const ID = '0195f0a0-0000-7000-8000-000000000009';
const STAGE = '0195f0a0-0000-7000-8000-000000000010';

interface Call {
  method: string;
  path: string;
  body: unknown;
}

function backend(responses: Record<string, unknown>) {
  const calls: Call[] = [];
  const fetcher: typeof fetch = async (input, init) => {
    const path = String(input);
    const method = init?.method ?? 'GET';
    calls.push({ method, path, body: init?.body ? JSON.parse(String(init.body)) : undefined });
    const found = responses[`${method} ${path}`] ?? responses[`${method} ${path.split('?')[0]}`];
    return found === undefined
      ? new Response(JSON.stringify({ title: 'Не знайдено', status: 404 }), { status: 404 })
      : new Response(JSON.stringify(found), { status: 200 });
  };
  return { calls, fetcher };
}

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

function show(role: Role, responses: Record<string, unknown>, page: ReactNode) {
  const { calls, fetcher } = backend(responses);
  render(
    <SessionContextProvider value={session({ roles: [role], subject: 'me' }, fetcher)}>{page}</SessionContextProvider>,
  );
  return calls;
}

const campaign = {
  id: ID,
  title: 'Пекарня',
  contractType: 'REVENUE_SHARE',
  status: 'FUNDRAISING',
  targetAmountMinor: 100000000,
  sharePriceMinor: 50000,
  raisedMinor: 2500000,
  fundingDeadline: '2027-06-01T00:00:00Z',
  issuerUserId: 'me',
  issuer: { legalName: 'ФОП Хліб', regionCode: 'UA-63', industryCode: '10.71', foundedOn: '2019-01-01' },
  createdAt: '2027-02-01T00:00:00Z',
};

const details = {
  ...campaign,
  terms: { revenueShareBp: 800, returnCapBp: 15000 },
  stages: [{ id: STAGE, campaignId: ID, seq: 1, title: 'Ремонт', trancheBp: 10000, status: 'PENDING', verifierId: 'me' }],
};

const assessment = {
  campaignId: ID,
  score: 5012,
  ratingClass: 'C',
  factors: [
    { name: 'history', score: 9000, weightBp: 1500 },
    { name: 'size', score: 6000, weightBp: 1500 },
    { name: 'industry', score: 7000, weightBp: 1500 },
    { name: 'weather', score: 8000, weightBp: 2000 },
    { name: 'war', score: 750, weightBp: 3500 },
  ],
  simulation: { scenarios: 10000, expectedReturnBp: 1200, lossProbabilityBp: 2100, valueAtRisk95Bp: 6500 },
  regionRisk: { regionCode: 'UA-63', adverseWeatherProbabilityBp: 1000, minedAreaShareBp: 2500, distanceToCombatZoneKm: 20 },
  computedAt: '2027-02-01T00:00:00Z',
  stale: false,
};

describe('Web UI screens', () => {
  it('asks an anonymous visitor to sign in', () => {
    render(
      <SessionContextProvider value={session({})}>
        <App />
      </SessionContextProvider>,
    );
    expect(screen.getByRole('button', { name: 'Увійти' })).toBeTruthy();
  });

  it('SRS-FUN-20: shows only the menu items of the user roles', () => {
    const user = { profile: { sub: 'u', preferred_username: 'investor' }, access_token: 't', expired: false } as unknown as User;
    window.location.hash = '#/unknown';
    render(
      <SessionContextProvider value={session({ user, subject: 'u', roles: ['investor'] })}>
        <App />
      </SessionContextProvider>,
    );
    expect(screen.getByText('Мої інвестиції')).toBeTruthy();
    expect(screen.getByText('Підбір портфеля')).toBeTruthy();
    expect(screen.queryByText('Перевірка етапів')).toBeNull();
    expect(screen.queryByText('Модерація')).toBeNull();
  });

  it('lists fundraising campaigns with the business, amounts and risk marks', async () => {
    const calls = show(
      'investor',
      { 'GET /api/v1/campaigns': { items: [campaign] }, [`GET /api/v1/campaigns/${ID}/assessment`]: assessment },
      <CampaignsPage />,
    );
    await waitFor(() => expect(screen.getByText('Поруч із зоною бойових дій')).toBeTruthy());
    expect(screen.getByText('Пекарня')).toBeTruthy();
    expect(screen.getByText(/ФОП Хліб/)).toBeTruthy();
    expect(screen.getByText('25 000,00 грн')).toBeTruthy();
    expect(calls[0].path).toBe('/api/v1/campaigns?status=FUNDRAISING');
  });

  it('SRS-FUN-06, SRS-FUN-07: the campaign page explains the rating and warns about the profile', async () => {
    show(
      'investor',
      {
        [`GET /api/v1/campaigns/${ID}`]: details,
        [`GET /api/v1/campaigns/${ID}/assessment`]: assessment,
        'GET /api/v1/risk-profile': { profile: 'CONSERVATIVE', score: 6, questionnaireVersion: 1, answeredAt: '2027-02-01T00:00:00Z' },
      },
      <CampaignPage campaignId={ID} />,
    );
    await waitFor(() => expect(screen.getByText('Ризик вищий за ваш профіль')).toBeTruthy());
    expect(screen.getByText('Ризик замінування')).toBeTruthy();
    expect(screen.getByText('Воєнні ризики')).toBeTruthy();
    expect(screen.getByText('65,00 %')).toBeTruthy();
  });

  it('SRS-FUN-08: the questionnaire sends the answers in order and shows the profile', async () => {
    const questions = ['a', 'b', 'c', 'd', 'e'].map((id) => ({
      id,
      text: `Питання ${id}`,
      options: [1, 2, 3].map((value) => ({ value, text: `${id}${value}` })),
    }));
    const calls = show(
      'investor',
      {
        'GET /api/v1/risk-questionnaire': { version: 1, questions },
        'PUT /api/v1/risk-profile': { profile: 'MODERATE', score: 10, questionnaireVersion: 1, answeredAt: '2027-02-01T00:00:00Z' },
      },
      <RiskProfilePage />,
    );
    await waitFor(() => expect(screen.getByLabelText('a1')).toBeTruthy());
    const submit = screen.getByRole('button', { name: 'Визначити профіль' }) as HTMLButtonElement;
    expect(submit.disabled).toBe(true);
    ['e3', 'a1', 'b2', 'c1', 'd3'].forEach((label) => fireEvent.click(screen.getByLabelText(label)));
    expect(submit.disabled).toBe(false);
    fireEvent.click(submit);
    await waitFor(() => expect(screen.getByText('Ваш профіль: помірний')).toBeTruthy());
    expect(calls.find((c) => c.method === 'PUT')?.body).toEqual({ answers: [1, 2, 1, 3, 3] });
  });

  it('SRS-FUN-09: the portfolio page shows the allocation and links to investing', async () => {
    const calls = show(
      'investor',
      {
        'GET /api/v1/risk-profile': { profile: 'MODERATE', score: 10, questionnaireVersion: 1, answeredAt: '2027-02-01T00:00:00Z' },
        'POST /api/v1/portfolio-proposals': {
          profile: 'MODERATE',
          amountMinor: 2500050,
          allocatedMinor: 2500000,
          allocations: [
            { campaignId: ID, title: 'Пекарня', ratingClass: 'B', score: 7000, sharePriceMinor: 50000, shares: 50, amountMinor: 2500000 },
          ],
        },
      },
      <PortfolioPage />,
    );
    await waitFor(() => expect(screen.getByLabelText(/Скільки хочете інвестувати/)).toBeTruthy());
    fireEvent.change(screen.getByLabelText(/Скільки хочете інвестувати/), { target: { value: '25 000,50' } });
    fireEvent.click(screen.getByRole('button', { name: 'Запропонувати розподіл' }));
    await waitFor(() => expect(screen.getByText('Пекарня')).toBeTruthy());
    expect(calls.find((c) => c.method === 'POST')?.body).toEqual({ amountMinor: 2500050 });
    expect(screen.getByText('Перейти до інвестування').getAttribute('href')).toBe(`#/campaigns/${ID}?amount=25000`);
  });

  it('SRS-FUN-18: the issuer distributes the profit from the campaign card', async () => {
    const calls = show(
      'issuer',
      {
        'GET /api/v1/campaigns': { items: [{ ...campaign, status: 'DISTRIBUTION' }] },
        [`POST /api/v1/campaigns/${ID}/distributions`]: { id: STAGE },
      },
      <IssuerPage />,
    );
    await waitFor(() => expect(screen.getByLabelText(/Прибуток до розподілу/)).toBeTruthy());
    fireEvent.change(screen.getByLabelText(/Прибуток до розподілу/), { target: { value: '150 000' } });
    fireEvent.click(screen.getByRole('button', { name: 'Розподілити прибуток' }));
    await waitFor(() => expect(window.location.hash).toBe(`#/distributions/${STAGE}`));
    expect(calls.find((c) => c.method === 'POST')?.body).toMatchObject({ amountMinor: 15000000 });
  });

  it('SRS-FUN-12: a rejection needs a comment', async () => {
    const submitted = { ...details, status: 'ESCROW', stages: [{ ...details.stages[0], status: 'SUBMITTED' }] };
    const calls = show(
      'verifier',
      {
        'GET /api/v1/campaigns?status=ESCROW&limit=100': { items: [campaign] },
        'GET /api/v1/campaigns?status=STAGES_IN_PROGRESS&limit=100': { items: [] },
        [`GET /api/v1/campaigns/${ID}`]: submitted,
        [`PUT /api/v1/campaigns/${ID}/stages/${STAGE}/decision`]: details.stages[0],
      },
      <VerifierPage />,
    );
    await waitFor(() => expect(screen.getByText('Ремонт')).toBeTruthy());
    fireEvent.click(screen.getByRole('button', { name: 'Відхилити' }));
    expect(screen.getByText(/чому етап відхилено/)).toBeTruthy();
    expect(calls.some((c) => c.method === 'PUT')).toBe(false);
    fireEvent.change(screen.getByLabelText(/Коментар/), { target: { value: 'Немає актів' } });
    fireEvent.click(screen.getByRole('button', { name: 'Відхилити' }));
    await waitFor(() => expect(screen.getByText('Етап «Ремонт» відхилено')).toBeTruthy());
    expect(calls.find((c) => c.method === 'PUT')?.body).toEqual({ decision: 'REJECTED', comment: 'Немає актів' });
  });

  it('SRS-FUN-06: the administrator enters the scoring data taken from the issuer profile', async () => {
    const calls = show(
      'admin',
      {
        'GET /api/v1/campaigns': { items: [{ ...campaign, status: 'DRAFT' }] },
        [`PUT /api/v1/campaigns/${ID}/scoring-profile`]: {},
      },
      <AdminPage />,
    );
    await waitFor(() => expect(screen.getByText(/Немає рейтингу/)).toBeTruthy());
    fireEvent.change(screen.getByLabelText(/Річна виручка/), { target: { value: '850 000' } });
    fireEvent.change(screen.getByLabelText(/Цільова дохідність/), { target: { value: '24' } });
    fireEvent.click(screen.getByText('Розрахувати рейтинг'));
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT')).toBe(true));
    expect(calls.find((c) => c.method === 'PUT')?.body).toEqual({
      foundedOn: '2019-01-01',
      industryCode: '10.71',
      regionCode: 'UA-63',
      annualRevenueMinor: 85000000,
      targetReturnBp: 2400,
      returnCapBp: 15000,
    });
  });
});
