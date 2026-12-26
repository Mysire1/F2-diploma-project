import { useEffect, useState } from 'react';
import { ErrorNotice, Loading, Notice, PageHead, Stat } from '../components/ui';
import { describeError } from '../lib/api';
import { useSession } from '../lib/auth';
import { INVESTMENT_LABELS } from '../lib/labels';
import { formatMinor } from '../lib/money';
import { pollUntil } from '../lib/polling';
import type { CampaignDetails, Investment, InvestmentStatus } from '../lib/types';
import { useLoad } from '../lib/useLoad';

export const POLL_INTERVAL_MS = 2_000;
export const POLL_TIMEOUT_MS = 60_000;

const FINAL = new Set<InvestmentStatus>(['CONFIRMED', 'CANCELLED', 'FAILED']);

export function InvestmentPage({ investmentId }: { investmentId: string }) {
  const { api } = useSession();
  const [investment, setInvestment] = useState<Investment | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [timedOut, setTimedOut] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const campaignId = investment?.campaignId;
  const campaign = useLoad<CampaignDetails | null>(
    () => (campaignId ? api.get<CampaignDetails>(`/api/v1/campaigns/${campaignId}`) : Promise.resolve(null)),
    [campaignId],
  );

  useEffect(() => {
    let cancelled = false;
    setTimedOut(false);
    pollUntil(
      () => api.get<Investment>(`/api/v1/investments/${investmentId}`),
      (value) => FINAL.has(value.status),
      (value) => {
        if (!cancelled) {
          setInvestment(value);
        }
      },
      { intervalMs: POLL_INTERVAL_MS, timeoutMs: POLL_TIMEOUT_MS, cancelled: () => cancelled },
    )
      .then((outcome) => {
        if (!cancelled && outcome.kind === 'timeout') {
          setTimedOut(true);
        }
      })
      .catch((e: unknown) => {
        if (!cancelled) {
          setError(describeError(e));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [api, investmentId, attempt]);

  if (error) {
    return <ErrorNotice message={error} />;
  }
  if (!investment) {
    return <Loading />;
  }
  const { status } = investment;
  return (
    <section>
      <PageHead title="Інвестиція" lead={campaign.data?.title} />
      <div className="card stats">
        <Stat label="Сума" value={formatMinor(investment.amountMinor)} />
        <Stat label="Частки" value={investment.shares} />
        <Stat label="Стан" value={INVESTMENT_LABELS[status]} />
      </div>
      {status === 'RESERVED' && <Notice tone="accent">Суму зарезервовано за вами, створюємо платіж.</Notice>}
      {status === 'PAYMENT_PENDING' && (
        <div className="card">
          <h2>Залишилося оплатити</h2>
          <p className="muted">
            Резерв діє 15 хвилин. Сторінка оплати відкриється в новій вкладці, а цей екран оновиться сам.
          </p>
          {investment.paymentUrl && (
            <div>
              <a className="button" href={investment.paymentUrl} target="_blank" rel="noreferrer noopener">
                Перейти до оплати
              </a>
            </div>
          )}
        </div>
      )}
      {status === 'CONFIRMED' && (
        <Notice tone="ok" title="Готово, частки ваші">
          Гроші зберігаються на ескроу й надходитимуть бізнесу після підтвердження етапів.
        </Notice>
      )}
      {(status === 'FAILED' || status === 'CANCELLED') && (
        <Notice tone="danger" title={INVESTMENT_LABELS[status]}>
          Резерв знято. Можна спробувати ще раз зі сторінки кампанії.
        </Notice>
      )}
      {timedOut && (
        <Notice tone="warning" title="Статус ще не змінився">
          <button className="secondary" onClick={() => setAttempt(attempt + 1)}>
            Перевірити знову
          </button>
        </Notice>
      )}
      <div className="row">
        <a href={`#/campaigns/${investment.campaignId}`}>До кампанії</a>
        <a href="#/investments">Мої інвестиції</a>
      </div>
    </section>
  );
}
