import { useEffect, useState } from 'react';
import { describeError } from '../lib/api';
import { useSession } from '../lib/auth';
import { formatMinor } from '../lib/money';
import { pollUntil } from '../lib/polling';
import type { Investment, InvestmentStatus } from '../lib/types';

export const POLL_INTERVAL_MS = 2_000;
export const POLL_TIMEOUT_MS = 60_000;

export const INVESTMENT_LABELS: Record<InvestmentStatus, string> = {
  RESERVED: 'Суму зарезервовано, створюється платіж',
  PAYMENT_PENDING: 'Очікує оплати',
  CONFIRMED: 'Підтверджено',
  CANCELLED: 'Скасовано',
  FAILED: 'Платіж не пройшов',
};

const FINAL = new Set<InvestmentStatus>(['CONFIRMED', 'CANCELLED', 'FAILED']);

export function InvestmentPage({ investmentId }: { investmentId: string }) {
  const { api } = useSession();
  const [investment, setInvestment] = useState<Investment | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [timedOut, setTimedOut] = useState(false);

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
  }, [api, investmentId]);

  if (error) {
    return <p className="error">{error}</p>;
  }
  if (!investment) {
    return <p className="muted">Завантаження…</p>;
  }
  return (
    <section>
      <h1>Інвестиція</h1>
      <p>
        {formatMinor(investment.amountMinor)} · {investment.shares} част.
      </p>
      <p className={investment.status === 'CONFIRMED' ? 'ok' : FINAL.has(investment.status) ? 'error' : ''}>
        {INVESTMENT_LABELS[investment.status]}
      </p>
      {investment.status === 'PAYMENT_PENDING' && investment.paymentUrl && (
        <p>
          <a href={investment.paymentUrl} target="_blank" rel="noreferrer noopener">
            Перейти на сторінку оплати
          </a>
        </p>
      )}
      {timedOut && <p className="muted">Статус оновлюється довше за 60 с — перевірте сторінку пізніше.</p>}
      <a href={`#/campaigns/${investment.campaignId}`}>До кампанії</a>
    </section>
  );
}
