import type { ReactNode } from 'react';
import { optional } from '../lib/api';
import { useSession } from '../lib/auth';
import { industryName, regionName } from '../lib/directory';
import { CONTRACT_LABELS } from '../lib/labels';
import { formatMinor } from '../lib/money';
import { riskAlerts } from '../lib/risk';
import type { Assessment, CampaignSummary } from '../lib/types';
import { useLoad } from '../lib/useLoad';
import { ProgressBar, RatingBadge, RiskTags, StatusBadge } from './ui';

export function useAssessment(campaignId: string, enabled = true) {
  const { api, roles } = useSession();
  const allowed = enabled && roles.some((role) => role !== 'verifier');
  return useLoad<Assessment | null>(
    () =>
      allowed
        ? optional(api.get<Assessment>(`/api/v1/campaigns/${campaignId}/assessment`), [404, 503])
        : Promise.resolve(null),
    [campaignId, allowed],
  );
}

export function CampaignCard({ campaign, children }: { campaign: CampaignSummary; children?: ReactNode }) {
  const assessment = useAssessment(campaign.id);
  return (
    <article className="card campaign-card">
      <div className="card-top">
        <StatusBadge status={campaign.status} />
        <RatingBadge rating={assessment.data?.ratingClass} />
      </div>
      <h3>
        <a href={`#/campaigns/${campaign.id}`}>{campaign.title}</a>
      </h3>
      <p className="muted">
        {campaign.issuer.legalName}
        <br />
        {regionName(campaign.issuer.regionCode)} · {industryName(campaign.issuer.industryCode)}
      </p>
      <RiskTags alerts={riskAlerts(assessment.data?.regionRisk)} />
      <div className="card-bottom">
        <ProgressBar value={campaign.raisedMinor} max={campaign.targetAmountMinor} label="Зібрано коштів" />
        <p>
          <strong>{formatMinor(campaign.raisedMinor)}</strong>{' '}
          <span className="muted">з {formatMinor(campaign.targetAmountMinor)}</span>
        </p>
        <p className="muted">
          {CONTRACT_LABELS[campaign.contractType]} · {formatMinor(campaign.sharePriceMinor)} за частку
        </p>
        {children}
      </div>
    </article>
  );
}
