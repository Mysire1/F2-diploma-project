import { useState, type FormEvent } from 'react';
import { describeError, newIdempotencyKey } from '../lib/api';
import { useSession } from '../lib/auth';
import { formatBp, formatMinor, parseMinor } from '../lib/money';
import { navigate } from '../lib/router';
import type { Assessment, CampaignDetails, Investment } from '../lib/types';
import { useLoad } from '../lib/useLoad';
import { STATUS_LABELS } from './CampaignsPage';

const TRADABLE = new Set(['ESCROW', 'STAGES_IN_PROGRESS', 'SALES', 'DISTRIBUTION']);

export function CampaignPage({ campaignId }: { campaignId: string }) {
  const { api, roles } = useSession();
  const campaign = useLoad(() => api.get<CampaignDetails>(`/api/v1/campaigns/${campaignId}`), [campaignId]);
  const assessment = useLoad(
    () => api.get<Assessment>(`/api/v1/campaigns/${campaignId}/assessment`),
    [campaignId],
  );
  const [amount, setAmount] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [key] = useState(newIdempotencyKey);

  const c = campaign.data;
  if (campaign.error) {
    return <p className="error">{campaign.error}</p>;
  }
  if (!c) {
    return <p className="muted">Завантаження…</p>;
  }

  const invest = async (event: FormEvent) => {
    event.preventDefault();
    const minor = parseMinor(amount);
    if (minor === null) {
      setError('Введіть суму у форматі 2500,00');
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const created = await api.request<Investment>('POST', `/api/v1/campaigns/${campaignId}/investments`, {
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
    <section>
      <h1>{c.title}</h1>
      <p>
        {STATUS_LABELS[c.status]} · {c.contractType === 'FORWARD' ? 'Форвардний контракт' : 'Частка виручки'} ·
        збір до {new Date(c.fundingDeadline).toLocaleDateString('uk-UA')}
      </p>
      <p>
        Зібрано {formatMinor(c.raisedMinor)} з {formatMinor(c.targetAmountMinor)}; ціна частки{' '}
        {formatMinor(c.sharePriceMinor)}.
      </p>
      {c.contractType === 'FORWARD' ? (
        <p>
          Продукція: {(c.terms.productQuantityMilli ?? 0) / 1000} {c.terms.productUnit}, знижка{' '}
          {formatBp(c.terms.discountBp ?? 0)}.
        </p>
      ) : (
        <p>
          Частка виручки {formatBp(c.terms.revenueShareBp ?? 0)}, обмеження повернення{' '}
          {formatBp(c.terms.returnCapBp ?? 0)}.
        </p>
      )}
      {assessment.data && (
        <p>
          Рейтинг {assessment.data.ratingClass} ({assessment.data.score}); очікувана дохідність{' '}
          {formatBp(assessment.data.simulation.expectedReturnBp)}, імовірність збитку{' '}
          {formatBp(assessment.data.simulation.lossProbabilityBp)}
          {assessment.data.stale && <span className="muted"> (оцінка застаріла)</span>}.
        </p>
      )}
      <h2>Етапи робіт</h2>
      <table>
        <thead>
          <tr>
            <th>№</th>
            <th>Етап</th>
            <th className="num">Транш</th>
            <th>Стан</th>
          </tr>
        </thead>
        <tbody>
          {c.stages.map((s) => (
            <tr key={s.id}>
              <td>{s.seq}</td>
              <td>{s.title}</td>
              <td className="num">{formatBp(s.trancheBp)}</td>
              <td>{s.status}</td>
            </tr>
          ))}
        </tbody>
      </table>
      {roles.includes('investor') && c.status === 'FUNDRAISING' && (
        <form onSubmit={invest}>
          <label>
            Сума інвестиції, грн (кратна ціні частки, від 1000,00 до 1 000 000,00)
            <input value={amount} onChange={(e) => setAmount(e.target.value)} inputMode="decimal" required />
          </label>
          <button disabled={busy}>Інвестувати</button>
          {error && <p className="error">{error}</p>}
        </form>
      )}
      {TRADABLE.has(c.status) && <a href={`#/instruments/${c.id}`}>Вторинний ринок часток</a>}
    </section>
  );
}
