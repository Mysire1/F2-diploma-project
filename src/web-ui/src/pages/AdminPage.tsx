import { useState } from 'react';
import { useAssessment } from '../components/CampaignCard';
import { DistributionForm } from '../components/DistributionForm';
import { ScoringForm } from '../components/ScoringForm';
import { Empty, ErrorNotice, Field, Loading, Notice, PageHead, Pipeline, RatingBadge, RiskTags } from '../components/ui';
import { describeError } from '../lib/api';
import { useSession } from '../lib/auth';
import { regionName } from '../lib/directory';
import { STATUS_LABELS } from '../lib/labels';
import { formatMinor } from '../lib/money';
import { riskAlerts } from '../lib/risk';
import type { CampaignStatus, CampaignSummary, Page } from '../lib/types';
import { useLoad } from '../lib/useLoad';

export const NEXT_STATUSES: Record<CampaignStatus, CampaignStatus[]> = {
  DRAFT: ['FUNDRAISING', 'CANCELLED'],
  FUNDRAISING: ['ESCROW', 'CANCELLED'],
  ESCROW: ['STAGES_IN_PROGRESS'],
  STAGES_IN_PROGRESS: ['SALES'],
  SALES: ['DISTRIBUTION'],
  DISTRIBUTION: ['COMPLETED'],
  COMPLETED: [],
  CANCELLED: [],
};

const ACTIONS: Record<CampaignStatus, string> = {
  DRAFT: '',
  FUNDRAISING: 'Схвалити й відкрити збір',
  ESCROW: 'Завершити збір коштів',
  STAGES_IN_PROGRESS: 'Почати виконання етапів',
  SALES: 'Перейти до продажу продукції',
  DISTRIBUTION: 'Відкрити розподіл прибутку',
  COMPLETED: 'Завершити кампанію',
  CANCELLED: 'Скасувати кампанію',
};

export function AdminPage() {
  const { api } = useSession();
  const [status, setStatus] = useState<CampaignStatus | ''>('');
  const [message, setMessage] = useState<string | null>(null);
  const campaigns = useLoad(
    () => api.get<Page<CampaignSummary>>(`/api/v1/campaigns?limit=100${status ? `&status=${status}` : ''}`),
    [status],
  );

  return (
    <section>
      <PageHead
        title="Модерація кампаній"
        lead="Нові кампанії видно інвесторам лише після схвалення."
        actions={
          <Field label="Стан">
            <select value={status} onChange={(e) => setStatus(e.target.value as CampaignStatus | '')}>
              <option value="">Усі</option>
              {Object.entries(STATUS_LABELS).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          </Field>
        }
      />
      <ErrorNotice message={campaigns.error} />
      {message && <Notice tone="ok">{message}</Notice>}
      {!campaigns.data && !campaigns.error && <Loading />}
      {campaigns.data?.items.length === 0 && <Empty title="Кампаній у цьому стані немає" />}
      {campaigns.data?.items.map((c) => (
        <ModeratedCampaign
          key={c.id}
          campaign={c}
          onMoved={(text) => {
            setMessage(text);
            campaigns.reload();
          }}
        />
      ))}
    </section>
  );
}

function ModeratedCampaign({ campaign, onMoved }: { campaign: CampaignSummary; onMoved: (message: string) => void }) {
  const { api } = useSession();
  const assessment = useAssessment(campaign.id);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const open = campaign.status === 'DRAFT' || campaign.status === 'FUNDRAISING';

  const move = async (target: CampaignStatus) => {
    if (target === 'CANCELLED' && !window.confirm(`Скасувати кампанію «${campaign.title}»? Повернути її не можна.`)) {
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await api.request('POST', `/api/v1/campaigns/${campaign.id}/transitions`, {
        body: { targetStatus: target, reason: 'Рішення адміністратора' },
      });
      onMoved(`«${campaign.title}»: ${STATUS_LABELS[target].toLowerCase()}`);
    } catch (e) {
      setError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <article className="card">
      <div className="card-top">
        <div>
          <h2>
            <a href={`#/campaigns/${campaign.id}`}>{campaign.title}</a>
          </h2>
          <p className="muted">
            {campaign.issuer.legalName}, {regionName(campaign.issuer.regionCode)}. Зібрано {formatMinor(campaign.raisedMinor)}{' '}
            з {formatMinor(campaign.targetAmountMinor)}
          </p>
        </div>
        <RatingBadge rating={assessment.data?.ratingClass} />
      </div>
      <RiskTags alerts={riskAlerts(assessment.data?.regionRisk)} />
      <Pipeline status={campaign.status} />
      {open && assessment.loaded && !assessment.data && (
        <Notice tone="warning">Немає рейтингу: інвестори не побачать ризиків, а кампанія не потрапить у підбір портфеля.</Notice>
      )}
      {open && (
        <details>
          <summary>{assessment.data ? 'Перерахувати рейтинг' : 'Внести дані для рейтингу'}</summary>
          <ScoringForm campaign={campaign} onSaved={assessment.reload} />
        </details>
      )}
      {campaign.status === 'DISTRIBUTION' && (
        <details>
          <summary>Розподілити прибуток</summary>
          <DistributionForm campaignId={campaign.id} />
        </details>
      )}
      <ErrorNotice message={error} />
      <div className="row">
        {NEXT_STATUSES[campaign.status].map((target) => (
          <button
            key={target}
            className={target === 'CANCELLED' ? 'danger' : undefined}
            disabled={busy}
            onClick={() => void move(target)}
          >
            {ACTIONS[target]}
          </button>
        ))}
      </div>
    </article>
  );
}
