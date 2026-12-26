import { useState } from 'react';
import { Badge, Empty, ErrorNotice, Field, Loading, Notice, PageHead } from '../components/ui';
import { describeError } from '../lib/api';
import { useSession } from '../lib/auth';
import { regionName } from '../lib/directory';
import { STAGE_LABELS } from '../lib/labels';
import { formatBp } from '../lib/money';
import type { CampaignDetails, CampaignSummary, Page, WorkStage } from '../lib/types';
import { useLoad } from '../lib/useLoad';

interface Review {
  campaign: CampaignDetails;
  stage: WorkStage;
}

export function VerifierPage() {
  const { api, subject } = useSession();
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
      campaign.stages.filter((stage) => stage.verifierId === subject).map((stage): Review => ({ campaign, stage })),
    );
  }, [subject]);
  const submitted = reviews.data?.filter((r) => r.stage.status === 'SUBMITTED') ?? [];
  const others = reviews.data?.filter((r) => r.stage.status !== 'SUBMITTED') ?? [];

  return (
    <section>
      <PageHead title="Перевірка етапів" lead="Підтвердження вивільняє бізнесу транш з ескроу. Скасувати його не можна." />
      <ErrorNotice message={reviews.error} />
      {message && <Notice tone="ok">{message}</Notice>}
      {!reviews.data && !reviews.error && <Loading />}
      {reviews.data && submitted.length === 0 && (
        <Empty title="Немає етапів на перевірку">Вони з'являться, коли бізнес подасть виконану роботу.</Empty>
      )}
      {submitted.map((review) => (
        <ReviewCard
          key={review.stage.id}
          review={review}
          onDecided={(text) => {
            setMessage(text);
            reviews.reload();
          }}
        />
      ))}
      {others.length > 0 && (
        <div className="card table-wrap">
          <h2>Інші призначені етапи</h2>
          <table>
            <thead>
              <tr>
                <th>Кампанія</th>
                <th>Етап</th>
                <th className="num">Транш</th>
                <th>Стан</th>
              </tr>
            </thead>
            <tbody>
              {others.map(({ campaign, stage }) => (
                <tr key={stage.id}>
                  <td>
                    <a href={`#/campaigns/${campaign.id}`}>{campaign.title}</a>
                  </td>
                  <td>{stage.title}</td>
                  <td className="num">{formatBp(stage.trancheBp)}</td>
                  <td>
                    <Badge tone={stage.status === 'APPROVED' ? 'ok' : stage.status === 'REJECTED' ? 'danger' : 'neutral'}>
                      {STAGE_LABELS[stage.status]}
                    </Badge>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

function ReviewCard({ review, onDecided }: { review: Review; onDecided: (message: string) => void }) {
  const { api } = useSession();
  const { campaign, stage } = review;
  const [comment, setComment] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const decide = async (decision: 'APPROVED' | 'REJECTED') => {
    if (decision === 'REJECTED' && !comment.trim()) {
      setError('Напишіть, чому етап відхилено: бізнес має знати, що виправити');
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await api.request('PUT', `/api/v1/campaigns/${campaign.id}/stages/${stage.id}/decision`, {
        body: { decision, comment: comment.trim() || undefined },
      });
      onDecided(`Етап «${stage.title}» ${decision === 'APPROVED' ? 'підтверджено' : 'відхилено'}`);
    } catch (e) {
      setError(describeError(e));
      setBusy(false);
    }
  };

  return (
    <article className="card">
      <div>
        <h2>{stage.title}</h2>
        <p className="muted">
          <a href={`#/campaigns/${campaign.id}`}>{campaign.title}</a>, {campaign.issuer.legalName},{' '}
          {regionName(campaign.issuer.regionCode)}
        </p>
      </div>
      <p>
        Етап {stage.seq} з {campaign.stages.length}, транш {formatBp(stage.trancheBp)} зібраних коштів.
      </p>
      <Field label="Коментар" hint="Обов'язковий, якщо відхиляєте.">
        <input value={comment} onChange={(e) => setComment(e.target.value)} maxLength={500} />
      </Field>
      <ErrorNotice message={error} />
      <div className="row">
        <button disabled={busy} onClick={() => void decide('APPROVED')}>
          Підтвердити виконання
        </button>
        <button className="danger" disabled={busy} onClick={() => void decide('REJECTED')}>
          Відхилити
        </button>
      </div>
    </article>
  );
}
