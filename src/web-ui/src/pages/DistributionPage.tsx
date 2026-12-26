import { useEffect, useState } from 'react';
import { ErrorNotice, Loading, Notice, PageHead, ProgressBar, Stat } from '../components/ui';
import { describeError } from '../lib/api';
import { useSession } from '../lib/auth';
import { DISTRIBUTION_LABELS } from '../lib/labels';
import { formatMinor } from '../lib/money';
import { pollUntil } from '../lib/polling';
import type { Distribution } from '../lib/types';

export function DistributionPage({ distributionId }: { distributionId: string }) {
  const { api } = useSession();
  const [distribution, setDistribution] = useState<Distribution | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    pollUntil(
      () => api.get<Distribution>(`/api/v1/distributions/${distributionId}`),
      (value) => value.status === 'COMPLETED' || value.status === 'FAILED',
      (value) => {
        if (!cancelled) {
          setDistribution(value);
        }
      },
      { intervalMs: 2_000, timeoutMs: 60_000, cancelled: () => cancelled },
    ).catch((e: unknown) => {
      if (!cancelled) {
        setError(describeError(e));
      }
    });
    return () => {
      cancelled = true;
    };
  }, [api, distributionId]);

  if (error) {
    return <ErrorNotice message={error} />;
  }
  if (!distribution) {
    return <Loading />;
  }
  return (
    <section>
      <PageHead
        title="Розподіл прибутку"
        lead={`Власники часток на ${new Date(distribution.recordDate).toLocaleDateString('uk-UA')}`}
      />
      <div className="card">
        <ProgressBar value={distribution.paidMinor} max={distribution.amountMinor} label="Виплачено" />
        <div className="stats">
          <Stat label="Сума" value={formatMinor(distribution.amountMinor)} />
          <Stat label="Виплачено" value={formatMinor(distribution.paidMinor)} />
          <Stat label="Власників" value={distribution.holders} />
          <Stat label="Часток" value={distribution.totalShares} />
        </div>
      </div>
      <Notice tone={distribution.status === 'COMPLETED' ? 'ok' : distribution.status === 'FAILED' ? 'danger' : 'accent'}>
        {DISTRIBUTION_LABELS[distribution.status]}
      </Notice>
      <a href={`#/campaigns/${distribution.campaignId}`}>До кампанії</a>
    </section>
  );
}
