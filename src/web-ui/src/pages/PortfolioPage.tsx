import { useState, type FormEvent } from 'react';
import { Empty, ErrorNotice, Field, Loading, PageHead, RatingBadge, Stat } from '../components/ui';
import { describeError, optional } from '../lib/api';
import { useSession } from '../lib/auth';
import { PROFILE_LABELS } from '../lib/labels';
import { formatMinor, minorToInput, parseMinor } from '../lib/money';
import { ALLOWED_RATINGS } from '../lib/risk';
import type { PortfolioProposal, RiskProfile } from '../lib/types';
import { useLoad } from '../lib/useLoad';

export function PortfolioPage() {
  const { api } = useSession();
  const profile = useLoad(
    async () => ({ value: await optional(api.get<RiskProfile>('/api/v1/risk-profile')) }),
    [],
  );
  const [amount, setAmount] = useState('');
  const [proposal, setProposal] = useState<PortfolioProposal | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  if (profile.error) {
    return <ErrorNotice message={profile.error} />;
  }
  if (!profile.data) {
    return <Loading />;
  }
  const known = profile.data.value;
  if (!known) {
    return (
      <section>
        <PageHead title="Підбір портфеля" />
        <Empty title="Спершу визначимо ваш профіль ризику">
          <p>Від нього залежить, які кампанії потраплять у пропозицію.</p>
          <p className="row">
            <a className="button" href="#/risk-profile">
              Пройти опитування
            </a>
          </p>
        </Empty>
      </section>
    );
  }

  const propose = async (event: FormEvent) => {
    event.preventDefault();
    const amountMinor = parseMinor(amount);
    if (amountMinor === null) {
      setError('Введіть суму, наприклад 25 000 або 25 000,50');
      return;
    }
    setBusy(true);
    setError(null);
    try {
      setProposal(await api.request<PortfolioProposal>('POST', '/api/v1/portfolio-proposals', { body: { amountMinor } }));
    } catch (e) {
      setProposal(null);
      setError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <section>
      <PageHead
        title="Підбір портфеля"
        lead={
          <>
            Ваш профіль: {PROFILE_LABELS[known.profile].toLowerCase()}, підходять рейтинги{' '}
            {ALLOWED_RATINGS[known.profile].join(', ')}. <a href="#/risk-profile">Змінити</a>
          </>
        }
      />
      <form className="card" onSubmit={propose}>
        <Field label="Скільки хочете інвестувати, грн" hint="Від 1 000 до 1 000 000 грн">
          <input value={amount} onChange={(e) => setAmount(e.target.value)} inputMode="decimal" placeholder="25 000" required />
        </Field>
        <ErrorNotice message={error} />
        <div>
          <button disabled={busy}>Запропонувати розподіл</button>
        </div>
      </form>
      {proposal && proposal.allocations.length === 0 && (
        <Empty title="Зараз немає кампаній, що відповідають вашому профілю">
          Спробуйте іншу суму або поверніться, коли відкриються нові кампанії.
        </Empty>
      )}
      {proposal && proposal.allocations.length > 0 && (
        <>
          <div className="card stats">
            <Stat label="Розподілено" value={formatMinor(proposal.allocatedMinor)} />
            <Stat
              label="Залишок"
              value={formatMinor(proposal.amountMinor - proposal.allocatedMinor)}
              hint={proposal.amountMinor > proposal.allocatedMinor && 'Менший за ціну будь-якої частки'}
            />
            <Stat label="Кампаній" value={proposal.allocations.length} />
          </div>
          <div className="grid">
            {proposal.allocations.map((a) => (
              <article className="card" key={a.campaignId}>
                <div className="card-top">
                  <h3>{a.title ?? 'Кампанія'}</h3>
                  <RatingBadge rating={a.ratingClass} />
                </div>
                <Stat
                  label={`${a.shares} част. по ${formatMinor(a.sharePriceMinor)}`}
                  value={formatMinor(a.amountMinor)}
                />
                <a
                  className="button"
                  href={`#/campaigns/${a.campaignId}?amount=${encodeURIComponent(minorToInput(a.amountMinor))}`}
                >
                  Перейти до інвестування
                </a>
              </article>
            ))}
          </div>
          <p className="muted">Це пропозиція, а не інвестиція: кожну кампанію ви підтверджуєте окремо.</p>
        </>
      )}
    </section>
  );
}
