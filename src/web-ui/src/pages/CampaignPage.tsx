import { useState, type FormEvent } from 'react';
import { useAssessment } from '../components/CampaignCard';
import {
  Badge,
  ErrorNotice,
  Field,
  Loading,
  Notice,
  PageHead,
  Pipeline,
  ProgressBar,
  RatingBadge,
  Stat,
  type Tone,
} from '../components/ui';
import { describeError, newIdempotencyKey, optional } from '../lib/api';
import { useSession } from '../lib/auth';
import { industryName, regionName, verifierName } from '../lib/directory';
import { CONTRACT_LABELS, FACTOR_LABELS, PROFILE_LABELS, STAGE_LABELS } from '../lib/labels';
import { formatBp, formatMinor, parseMinor } from '../lib/money';
import { navigate } from '../lib/router';
import { fitsProfile, riskAlerts } from '../lib/risk';
import type { Assessment, CampaignDetails, Investment, RiskProfile, StageStatus } from '../lib/types';
import { useLoad } from '../lib/useLoad';

const TRADABLE = new Set(['ESCROW', 'STAGES_IN_PROGRESS', 'SALES', 'DISTRIBUTION']);

const STAGE_TONES: Record<StageStatus, Tone> = {
  PENDING: 'neutral',
  SUBMITTED: 'warning',
  APPROVED: 'ok',
  REJECTED: 'danger',
};

function terms(c: CampaignDetails): string {
  return c.contractType === 'FORWARD'
    ? `${((c.terms.productQuantityMilli ?? 0) / 1000).toLocaleString('uk-UA')} ${c.terms.productUnit} продукції зі знижкою ${formatBp(c.terms.discountBp ?? 0)}`
    : `${formatBp(c.terms.revenueShareBp ?? 0)} виручки, повернення не більше ${formatBp(c.terms.returnCapBp ?? 0)} від вкладеного`;
}

export function CampaignPage({ campaignId, suggestedAmount = '' }: { campaignId: string; suggestedAmount?: string }) {
  const { api, roles } = useSession();
  const campaign = useLoad(() => api.get<CampaignDetails>(`/api/v1/campaigns/${campaignId}`), [campaignId]);
  const assessment = useAssessment(campaignId);
  const c = campaign.data;
  if (campaign.error) {
    return <ErrorNotice message={campaign.error} />;
  }
  if (!c) {
    return <Loading />;
  }
  const investor = roles.includes('investor');
  const alerts = riskAlerts(assessment.data?.regionRisk);

  return (
    <section>
      <PageHead title={c.title} lead={`${c.issuer.legalName}, ${regionName(c.issuer.regionCode)}`} />
      <Pipeline status={c.status} />
      {alerts.length > 0 && (
        <div className="alerts">
          {alerts.map((alert) => (
            <Notice key={alert.kind} tone={alert.tone} title={alert.title}>
              {alert.text}
            </Notice>
          ))}
        </div>
      )}
      <div className="two-columns">
        <div className="stack">
          <div className="card">
            <h2>Бізнес</h2>
            <div className="stats">
              <Stat label="Компанія" value={c.issuer.legalName} />
              <Stat label="Регіон" value={regionName(c.issuer.regionCode)} />
              <Stat label="Діяльність" value={industryName(c.issuer.industryCode)} hint={`КВЕД ${c.issuer.industryCode}`} />
              <Stat label="Працює з" value={new Date(c.issuer.foundedOn).toLocaleDateString('uk-UA')} />
            </div>
          </div>
          <div className="card">
            <h2>Що отримає інвестор</h2>
            <p>
              <strong>{CONTRACT_LABELS[c.contractType]}:</strong> {terms(c)}.
            </p>
          </div>
          {assessment.data && <RatingCard assessment={assessment.data} />}
          {assessment.loaded && !assessment.data && !roles.every((role) => role === 'verifier') && (
            <Notice tone="neutral" title="Рейтинг ще не визначено">
              Адміністратор ще не вніс перевірені дані бізнесу, або джерело даних про ризики недоступне.
            </Notice>
          )}
          <div className="card">
            <h2>Етапи робіт</h2>
            <p className="muted">Після підтвердження етапу бізнес отримує лише його частину коштів.</p>
            <ol className="stages">
              {c.stages.map((s) => (
                <li key={s.id}>
                  <span className="stage-number">{s.seq}</span>
                  <span>
                    <strong>{s.title}</strong>
                    <br />
                    <span className="muted">Перевіряє: {verifierName(s.verifierId)}</span>
                  </span>
                  <span className="num">{formatBp(s.trancheBp)}</span>
                  <Badge tone={STAGE_TONES[s.status]}>{STAGE_LABELS[s.status]}</Badge>
                </li>
              ))}
            </ol>
          </div>
        </div>
        <aside className="stack side">
          <div className="card">
            <ProgressBar value={c.raisedMinor} max={c.targetAmountMinor} label="Зібрано коштів" />
            <Stat label="Зібрано" value={formatMinor(c.raisedMinor)} hint={`з ${formatMinor(c.targetAmountMinor)}`} />
            <Stat label="Ціна частки" value={formatMinor(c.sharePriceMinor)} />
            <Stat label="Збір до" value={new Date(c.fundingDeadline).toLocaleDateString('uk-UA')} />
            {investor && c.status === 'FUNDRAISING' && (
              <InvestForm campaign={c} assessment={assessment.data} suggestedAmount={suggestedAmount} />
            )}
            {c.status === 'DRAFT' && <p className="muted">Кампанія чекає на модерацію.</p>}
            {investor && TRADABLE.has(c.status) && (
              <a className="button" href={`#/instruments/${c.id}`}>
                Купити або продати частки
              </a>
            )}
          </div>
        </aside>
      </div>
    </section>
  );
}

function RatingCard({ assessment }: { assessment: Assessment }) {
  return (
    <div className="card">
      <div className="card-top rating-large">
        <div>
          <h2>Рейтинг і ризики</h2>
          <p className="muted">
            {(assessment.score / 100).toFixed(0)} балів зі 100
            {assessment.stale && ', оцінка застаріла'}
          </p>
        </div>
        <RatingBadge rating={assessment.ratingClass} />
      </div>
      {assessment.factors.map((f) => (
        <div key={f.name} className={`factor ${f.score < 4000 ? 'low' : f.score < 7000 ? 'middle' : ''}`}>
          <div className="factor-head">
            <span>
              {FACTOR_LABELS[f.name]} <span className="muted">вага {f.weightBp / 100} %</span>
            </span>
            <strong>{(f.score / 100).toFixed(0)}</strong>
          </div>
          <ProgressBar value={f.score} max={10000} label={FACTOR_LABELS[f.name]} />
        </div>
      ))}
      <p className="muted">Більше балів означає менший ризик.</p>
      <h3>Прогноз за {assessment.simulation.scenarios.toLocaleString('uk-UA')} сценаріїв</h3>
      <div className="stats">
        <Stat label="Очікувана дохідність" value={formatBp(assessment.simulation.expectedReturnBp)} />
        <Stat label="Імовірність збитку" value={formatBp(assessment.simulation.lossProbabilityBp)} />
        <Stat
          label="Можлива втрата"
          value={formatBp(assessment.simulation.valueAtRisk95Bp)}
          hint="не більша у 95 % сценаріїв"
        />
      </div>
      <p className="muted">Прогноз не гарантує прибутку. Дані про ризики регіонів демонстраційні.</p>
    </div>
  );
}

function InvestForm({
  campaign,
  assessment,
  suggestedAmount,
}: {
  campaign: CampaignDetails;
  assessment: Assessment | null;
  suggestedAmount: string;
}) {
  const { api } = useSession();
  const profile = useLoad(
    async () => ({ value: await optional(api.get<RiskProfile>('/api/v1/risk-profile')) }),
    [],
  );
  const [amount, setAmount] = useState(suggestedAmount);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [key] = useState(newIdempotencyKey);
  const minor = parseMinor(amount);
  const shares = minor === null ? 0 : Math.floor(minor / campaign.sharePriceMinor);
  const multiple = minor !== null && minor > 0 && minor % campaign.sharePriceMinor === 0;
  const known = profile.data?.value;

  const invest = async (event: FormEvent) => {
    event.preventDefault();
    if (minor === null) {
      setError('Введіть суму, наприклад 2500 або 2500,50');
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const created = await api.request<Investment>('POST', `/api/v1/campaigns/${campaign.id}/investments`, {
        body: { amountMinor: minor },
        idempotencyKey: key,
      });
      navigate(`/investments/${created.id}`);
    } catch (e) {
      setError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <form onSubmit={invest}>
      {profile.data && !known && (
        <Notice tone="warning" title="Профіль ризику не визначено">
          <a href="#/risk-profile">Пройдіть опитування</a>, щоб дізнатися, чи підходить вам ця кампанія.
        </Notice>
      )}
      {known && assessment && !fitsProfile(known.profile, assessment.ratingClass) && (
        <Notice tone="warning" title="Ризик вищий за ваш профіль">
          Рейтинг {assessment.ratingClass}, а ваш профіль – {PROFILE_LABELS[known.profile].toLowerCase()}.
        </Notice>
      )}
      <Field
        label="Сума інвестиції, грн"
        hint={
          multiple
            ? `Це ${shares} част.`
            : `Від 1 000 до 1 000 000 грн, кратно ${formatMinor(campaign.sharePriceMinor)}`
        }
      >
        <input value={amount} onChange={(e) => setAmount(e.target.value)} inputMode="decimal" required />
      </Field>
      <button disabled={busy}>Інвестувати</button>
      <ErrorNotice message={error} />
    </form>
  );
}
