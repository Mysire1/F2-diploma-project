import { useState } from 'react';
import { describeError } from '../lib/api';
import { useSession } from '../lib/auth';
import { formatBp } from '../lib/money';
import type { CampaignDetails, CampaignSummary, Page, WorkStage } from '../lib/types';
import { useLoad } from '../lib/useLoad';

interface Review {
  campaign: CampaignDetails;
  stage: WorkStage;
}

export function VerifierPage() {
  const { api, subject } = useSession();
  const [comments, setComments] = useState<Record<string, string>>({});
  const [message, setMessage] = useState<string | null>(null);
  const reviews = useLoad(async () => {
    const lists = await Promise.all(
      ['ESCROW', 'STAGES_IN_PROGRESS'].map((status) =>
        api.get<Page<CampaignSummary>>(`/api/v1/campaigns?status=${status}&limit=100`),
      ),
    );
    const details = await Promise.all(
      lists.flatMap((list) => list.items).map((c) => api.get<CampaignDetails>(`/api/v1/campaigns/${c.id}`)),
    );
    return details.flatMap((campaign) =>
      campaign.stages
        .filter((stage) => stage.verifierId === subject && stage.status === 'SUBMITTED')
        .map((stage): Review => ({ campaign, stage })),
    );
  }, [subject]);

  const decide = async (review: Review, decision: 'APPROVED' | 'REJECTED') => {
    setMessage(null);
    try {
      await api.request('PUT', `/api/v1/campaigns/${review.campaign.id}/stages/${review.stage.id}/decision`, {
        body: { decision, comment: comments[review.stage.id] || undefined },
      });
      setMessage(`Рішення щодо «${review.stage.title}» зафіксовано`);
      reviews.reload();
    } catch (e) {
      setMessage(describeError(e));
    }
  };

  return (
    <section>
      <h1>Етапи на перевірці</h1>
      {reviews.error && <p className="error">{reviews.error}</p>}
      {reviews.data?.length === 0 && <p className="muted">Немає поданих етапів.</p>}
      {reviews.data?.map((review) => (
        <article key={review.stage.id}>
          <h3>
            {review.campaign.title}: {review.stage.title} ({formatBp(review.stage.trancheBp)})
          </h3>
          <div className="row">
            <input
              placeholder="Коментар (обов'язковий для відхилення)"
              maxLength={500}
              value={comments[review.stage.id] ?? ''}
              onChange={(e) => setComments({ ...comments, [review.stage.id]: e.target.value })}
            />
            <button onClick={() => void decide(review, 'APPROVED')}>Підтвердити</button>
            <button onClick={() => void decide(review, 'REJECTED')}>Відхилити</button>
          </div>
        </article>
      ))}
      {message && <p>{message}</p>}
    </section>
  );
}
