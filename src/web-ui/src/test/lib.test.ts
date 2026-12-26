import { describe, expect, it } from 'vitest';
import { ApiClient, ApiError, describeError } from '../lib/api';
import { oidcSettings, returnHash, rolesOf } from '../lib/auth';
import { applyMessage, EMPTY_MARKET, addPlacedOrder, isActive, websocketUrl } from '../lib/market';
import { formatBp, formatMinor, minorToInput, parseMinor } from '../lib/money';
import { pollUntil } from '../lib/polling';
import { fitsProfile, riskAlerts } from '../lib/risk';
import { parseRoute } from '../lib/router';
import { buildCampaignRequest, type CampaignForm } from '../pages/CampaignFormPage';

const ID = '0195f0a0-0000-7000-8000-000000000001';

describe('money (SRS-NFR-DATA-01)', () => {
  it('formats kopecks without floating point', () => {
    expect(formatMinor(123456789)).toBe('1\u00a0234\u00a0567,89\u00a0грн');
    expect(formatMinor(5)).toBe('0,05\u00a0грн');
    expect(formatMinor(-100)).toBe('-1,00\u00a0грн');
  });

  it('parses hryvnias into kopecks and rejects malformed input', () => {
    expect(parseMinor('520')).toBe(52000);
    expect(parseMinor('520,5')).toBe(52050);
    expect(parseMinor(' 0.07 ')).toBe(7);
    expect(parseMinor('25\u00a0000,50')).toBe(2500050);
    expect(parseMinor('1,234')).toBeNull();
    expect(parseMinor('-1')).toBeNull();
    expect(parseMinor('abc')).toBeNull();
  });

  it('turns kopecks back into an editable amount', () => {
    expect(minorToInput(2500000)).toBe('25000');
    expect(parseMinor(minorToInput(2500005))).toBe(2500005);
  });

  it('formats basis points as percent', () => {
    expect(formatBp(1250)).toBe('12,50\u00a0%');
  });
});

describe('router', () => {
  it('maps hashes to screens', () => {
    expect(parseRoute('').name).toBe('home');
    expect(parseRoute('#/issuer/new').name).toBe('campaign-new');
    expect(parseRoute(`#/campaigns/${ID}?amount=2500,50`).query.get('amount')).toBe('2500,50');
    expect(parseRoute(`#/campaigns/${ID}`).params.campaignId).toBe(ID);
    expect(parseRoute(`#/instruments/${ID}`).name).toBe('instrument');
    expect(parseRoute('#/investments?x=1').query.get('x')).toBe('1');
    expect(parseRoute('#/unknown').name).toBe('not-found');
  });
});

describe('investment polling (DF-1 step 7)', () => {
  it('polls every 2 s until a final status', async () => {
    const statuses = ['RESERVED', 'PAYMENT_PENDING', 'CONFIRMED'];
    const sleeps: number[] = [];
    let clock = 0;
    const seen: string[] = [];
    const outcome = await pollUntil(
      async () => statuses[seen.length],
      (s) => s === 'CONFIRMED',
      (s) => seen.push(s),
      {
        intervalMs: 2000,
        timeoutMs: 60000,
        now: () => clock,
        sleep: async (ms) => {
          sleeps.push(ms);
          clock += ms;
        },
      },
    );
    expect(outcome).toEqual({ kind: 'done', value: 'CONFIRMED' });
    expect(seen).toEqual(statuses);
    expect(sleeps).toEqual([2000, 2000]);
  });

  it('stops after 60 s without a final status', async () => {
    let clock = 0;
    let calls = 0;
    const outcome = await pollUntil(
      async () => {
        calls += 1;
        return 'PAYMENT_PENDING';
      },
      () => false,
      () => undefined,
      {
        intervalMs: 2000,
        timeoutMs: 60000,
        now: () => clock,
        sleep: async (ms) => {
          clock += ms;
        },
      },
    );
    expect(outcome.kind).toBe('timeout');
    expect(calls).toBe(31);
  });
});

describe('market stream (API-WS-01)', () => {
  it('applies snapshot, depth and own executions', () => {
    let state = applyMessage(EMPTY_MARKET, {
      type: 'SNAPSHOT',
      orders: [{ orderId: 'a', side: 'SELL', priceMinor: 52000, quantity: 10, remainingQuantity: 10, status: 'NEW' }],
      depth: { bids: [], asks: [{ priceMinor: 52000, quantity: 10 }] },
    });
    state = addPlacedOrder(state, {
      orderId: 'b',
      side: 'BUY',
      priceMinor: 52000,
      quantity: 4,
      remainingQuantity: 4,
      status: 'NEW',
    });
    state = applyMessage(state, { type: 'EXECUTION', orderId: 'a', filledQuantity: 4, priceMinor: 52000, status: 'PARTIALLY_FILLED' });
    state = applyMessage(state, { type: 'DEPTH', depth: { bids: [], asks: [{ priceMinor: 52000, quantity: 6 }] } });

    expect(state.orders.a.remainingQuantity).toBe(6);
    expect(isActive(state.orders.a)).toBe(true);
    expect(state.depth.asks[0].quantity).toBe(6);
    expect(state.executions).toHaveLength(1);
  });

  it('builds the WebSocket address from the page origin', () => {
    expect(websocketUrl({ protocol: 'https:', host: 'app.crowdinvest.local' } as Location, ID)).toBe(
      `wss://app.crowdinvest.local/ws/v1/instruments/${ID}/executions`,
    );
  });
});

describe('API client', () => {
  it('sends the bearer token and Idempotency-Key and turns Problem Details into ApiError', async () => {
    const calls: RequestInit[] = [];
    const client = new ApiClient(
      () => 'token-1',
      async (_input, init) => {
        calls.push(init ?? {});
        return new Response(JSON.stringify({ title: 'Недостатньо коштів', status: 422 }), {
          status: 422,
          headers: { 'Content-Type': 'application/problem+json' },
        });
      },
    );

    const error = await client
      .request('POST', '/api/v1/instruments/x/orders', { body: { quantity: 1 }, idempotencyKey: 'key-0000000000000001' })
      .catch((e: unknown) => e);

    const headers = calls[0].headers as Record<string, string>;
    expect(headers.Authorization).toBe('Bearer token-1');
    expect(headers['Idempotency-Key']).toBe('key-0000000000000001');
    expect(error).toBeInstanceOf(ApiError);
    expect(describeError(error)).toBe('Недостатньо коштів');
  });
});

describe('roles (SRS-FUN-20)', () => {
  it('reads realm roles from the access token', () => {
    const payload = btoa(JSON.stringify({ realm_access: { roles: ['investor', 'otp-required', 'admin'] } }))
      .replace(/=+$/, '');
    expect(rolesOf(`h.${payload}.s`)).toEqual(['investor', 'admin']);
    expect(rolesOf('broken')).toEqual([]);
  });
});

describe('campaign form (SRS-FUN-01)', () => {
  const form: CampaignForm = {
    title: 'Пшениця',
    contractType: 'FORWARD',
    target: '10000',
    sharePrice: '100',
    deadline: '2027-06-30',
    productUnit: 'кг',
    productQuantity: '5000,5',
    discountPercent: '15',
    revenueSharePercent: '',
    returnCapPercent: '',
    legalName: 'ФГ Колос',
    regionCode: 'UA-77',
    industryCode: '01.11',
    foundedOn: '2019-04-01',
    stages: [
      { title: 'Посів', tranchePercent: '30', verifierId: ID },
      { title: 'Збір', tranchePercent: '70', verifierId: ID },
    ],
  };

  it('converts hryvnias, percents and quantities to the API units', () => {
    const { request } = buildCampaignRequest(form) as { request: Record<string, unknown> };
    expect(request.targetAmountMinor).toBe(1000000);
    expect(request.sharePriceMinor).toBe(10000);
    expect(request.terms).toEqual({ productUnit: 'кг', productQuantityMilli: 5000500, discountBp: 1500 });
    expect((request.stages as Array<{ trancheBp: number }>).map((s) => s.trancheBp)).toEqual([3000, 7000]);
  });

  it('reports malformed amounts', () => {
    expect(buildCampaignRequest({ ...form, target: 'десять' }).error).toBeDefined();
  });

  it('checks the tranche total and the share multiple before sending', () => {
    const stages = [{ title: 'Посів', tranchePercent: '30', verifierId: ID }];
    expect(buildCampaignRequest({ ...form, stages }).error).toContain('100 %');
    expect(buildCampaignRequest({ ...form, sharePrice: '300' }).error).toContain('ділитися');
    expect(buildCampaignRequest({ ...form, discountPercent: '' }).error).toBeDefined();
  });
});

describe('region risk alerts (SRS-FUN-06)', () => {
  const risk = { regionCode: 'UA-63', adverseWeatherProbabilityBp: 1000, minedAreaShareBp: 0, distanceToCombatZoneKm: 600 };

  it('marks regions near the combat zone and mined regions', () => {
    const alerts = riskAlerts({ ...risk, minedAreaShareBp: 2500, distanceToCombatZoneKm: 20 });
    expect(alerts.map((a) => a.kind)).toEqual(['combat', 'mines']);
    expect(alerts.every((a) => a.tone === 'danger')).toBe(true);
    expect(alerts[0].text).toContain('20 км');
  });

  it('keeps the borders of the distance levels', () => {
    const kinds = (km: number) => riskAlerts({ ...risk, distanceToCombatZoneKm: km }).map((a) => a.title);
    expect(kinds(0)).toEqual(['Регіон у зоні бойових дій']);
    expect(kinds(49)).toEqual(['Поруч із зоною бойових дій']);
    expect(kinds(50)).toEqual(['Підвищений воєнний ризик']);
    expect(kinds(200)).toEqual([]);
    expect(riskAlerts(undefined)).toEqual([]);
  });
});

describe('risk profile (SRS-FUN-08)', () => {
  it('allows the same ratings as the portfolio allocator', () => {
    expect(fitsProfile('CONSERVATIVE', 'B')).toBe(false);
    expect(fitsProfile('MODERATE', 'B')).toBe(true);
    expect(fitsProfile('AGGRESSIVE', 'C')).toBe(true);
    expect(fitsProfile('AGGRESSIVE', 'D')).toBe(false);
  });
});

describe('return address after sign-in', () => {
  it('accepts only an in-app hash', () => {
    expect(returnHash('#/portfolio')).toBe('#/portfolio');
    expect(returnHash('https://example.com')).toBe('');
    expect(returnHash(undefined)).toBe('');
  });
});

describe('runtime configuration (M6.4)', () => {
  it('prefers the Keycloak address served in config.js', () => {
    expect(oidcSettings({ oidcAuthority: 'https://auth.crowdinvest.local/realms/crowdinvest' }).authority).toBe(
      'https://auth.crowdinvest.local/realms/crowdinvest',
    );
    expect(oidcSettings(undefined)).toEqual({
      authority: 'http://localhost:8180/realms/crowdinvest',
      clientId: 'web-ui',
    });
  });
});
