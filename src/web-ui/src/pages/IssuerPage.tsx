import { useState } from 'react';
import { DistributionForm } from '../components/DistributionForm';
import { Empty, ErrorNotice, Loading, Notice, PageHead, Pipeline, ProgressBar } from '../components/ui';
import { describeError } from '../lib/api';
import { useSession } from '../lib/auth';
import { formatMinor } from '../lib/money';
import type { CampaignDetails, CampaignStatus, CampaignSummary, Page } from '../lib/types';
import { useLoad } from '../lib/useLoad';

const HINTS: Record<CampaignStatus, string> = {
  DRAFT: 'Адміністратор перевіряє кампанію. Після цього почнеться збір коштів.',
  FUNDRAISING: 'Триває збір коштів. Гроші інвесторів зберігаються на ескроу.',
  ESCROW: 'Збір завершено. Виконайте перший етап і подайте його на перевірку.',
  STAGES_IN_PROGRESS: 'Подавайте етапи на перевірку, щоб отримувати наступні транші.',
  SALES: 'Продавайте продукцію. Розподіл прибутку відкриє адміністратор.',
  DISTRIBUTION: 'Вкажіть прибуток, який треба розподілити між власниками часток.',
  COMPLETED: 'Кампанію завершено.',
  CANCELLED: 'Кампанію скасовано.',
};

export function IssuerPage() {
  const { api, subject } = useSession();
  const campaigns = useLoad(() => api.get<Page<CampaignSummary>>('/api/v1/campaigns?limit=100'), []);
  const mine = campaigns.data?.items.filter((c) => c.issuerUserId === subject) ?? [];

  return (
    <section>
      <PageHead
        title="Мій бізнес"
        lead={mine[0]?.issuer.legalName}
        actions={
          <a className="button" href="#/issuer/new">
            Нова кампанія
          </a>
        }
      />
      <ErrorNotice message={campaigns.error} />
      {!campaigns.data && !campaigns.error && <Loading />}
      {campaigns.data && mine.length === 0 && (
        <Empty title="У вас ще немає кампаній">
          Опишіть бізнес, потрібну суму й етапи робіт, а адміністратор перевірить заявку.
        </Empty>
      )}
      {mine.map((c) => (
        <IssuerCampaign key={c.id} campaign={c} onChange={campaigns.reload} />
      ))}
    </section>
  );
}

function IssuerCampaign({ campaign, onChange }: { campaign: CampaignSummary; onChange: () => void }) {
  const { api } = useSession();
  const inStages = campaign.status === 'ESCROW' || campaign.status === 'STAGES_IN_PROGRESS';
  const details = useLoad<CampaignDetails | null>(
    () => (inStages ? api.get<CampaignDetails>(`/api/v1/campaigns/${campaign.id}`) : Promise.resolve(null)),
    [campaign.id, inStages],
  );
  const [error, setError] = useState<string | null>(null);
  const stages = details.data?.stages ?? [];
  const waiting = stages.find((s) => s.status === 'SUBMITTED');
  const next = stages.find((s) => s.status === 'PENDING' || s.status === 'REJECTED');

  const submitStage = async (stageId: string) => {
    setError(null);
    try {
      await api.request('PUT', `/api/v1/campaigns/${campaign.id}/stages/${stageId}/submission`);
      details.reload();
      onChange();
    } catch (e) {
      setError(describeError(e));
    }
  };

  return (
    <article className="card">
      <h2>
        <a href={`#/campaigns/${campaign.id}`}>{campaign.title}</a>
      </h2>
      <Pipeline status={campaign.status} />
      <ProgressBar value={campaign.raisedMinor} max={campaign.targetAmountMinor} label="Зібрано коштів" />
      <p>
        <strong>{formatMinor(campaign.raisedMinor)}</strong>{' '}
        <span className="muted">з {formatMinor(campaign.targetAmountMinor)}</span>
      </p>
      <p className="muted">{HINTS[campaign.status]}</p>
      {waiting && <Notice tone="warning">Етап «{waiting.title}» на перевірці у верифікатора.</Notice>}
      {!waiting && next && (
        <div className="row">
          <button onClick={() => void submitStage(next.id)}>Подати на перевірку: {next.title}</button>
          {next.status === 'REJECTED' && <span className="muted">Попереднє подання відхилено</span>}
        </div>
      )}
      {campaign.status === 'DISTRIBUTION' && <DistributionForm campaignId={campaign.id} />}
      <ErrorNotice message={error ?? details.error} />
    </article>
  );
}
