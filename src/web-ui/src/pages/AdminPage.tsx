import { useState } from 'react';
import { describeError } from '../lib/api';
import { useSession } from '../lib/auth';
import type { CampaignStatus, CampaignSummary, Page } from '../lib/types';
import { useLoad } from '../lib/useLoad';
import { STATUS_LABELS } from './CampaignsPage';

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

export function AdminPage() {
  const { api } = useSession();
  const [message, setMessage] = useState<string | null>(null);
  const campaigns = useLoad(() => api.get<Page<CampaignSummary>>('/api/v1/campaigns?limit=100'), []);

  const move = async (campaign: CampaignSummary, target: CampaignStatus) => {
    setMessage(null);
    try {
      await api.request('POST', `/api/v1/campaigns/${campaign.id}/transitions`, {
        body: { targetStatus: target, reason: 'Рішення адміністратора' },
      });
      setMessage(`«${campaign.title}»: ${STATUS_LABELS[campaign.status]} → ${STATUS_LABELS[target]}`);
      campaigns.reload();
    } catch (e) {
      setMessage(describeError(e));
    }
  };

  return (
    <section>
      <h1>Модерація кампаній</h1>
      {campaigns.error && <p className="error">{campaigns.error}</p>}
      <table>
        <tbody>
          {campaigns.data?.items.map((c) => (
            <tr key={c.id}>
              <td>
                <a href={`#/campaigns/${c.id}`}>{c.title}</a>
              </td>
              <td>{STATUS_LABELS[c.status]}</td>
              <td className="row">
                {NEXT_STATUSES[c.status].map((target) => (
                  <button key={target} onClick={() => void move(c, target)}>
                    {STATUS_LABELS[target]}
                  </button>
                ))}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      {message && <p>{message}</p>}
    </section>
  );
}
