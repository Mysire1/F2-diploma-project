import { useState, type FormEvent } from 'react';
import { describeError } from '../lib/api';
import { useSession } from '../lib/auth';
import { industryName, regionName } from '../lib/directory';
import { parseMinor } from '../lib/money';
import type { CampaignSummary } from '../lib/types';
import { ErrorNotice, Field } from './ui';

export function ScoringForm({ campaign, onSaved }: { campaign: CampaignSummary; onSaved: () => void }) {
  const { api } = useSession();
  const [revenue, setRevenue] = useState('');
  const [targetReturn, setTargetReturn] = useState('');
  const [returnCap, setReturnCap] = useState('150');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const { issuer } = campaign;

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    const annualRevenueMinor = parseMinor(revenue);
    const targetReturnBp = parseMinor(targetReturn);
    const returnCapBp = parseMinor(returnCap);
    if (annualRevenueMinor === null || targetReturnBp === null || returnCapBp === null) {
      setError('Заповніть усі поля числами');
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await api.request('PUT', `/api/v1/campaigns/${campaign.id}/scoring-profile`, {
        body: {
          foundedOn: issuer.foundedOn,
          industryCode: issuer.industryCode,
          regionCode: issuer.regionCode,
          annualRevenueMinor,
          targetReturnBp,
          returnCapBp,
        },
      });
      onSaved();
    } catch (e) {
      setError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <form onSubmit={submit}>
      <p className="muted">
        З анкети бізнесу: {regionName(issuer.regionCode)}, {industryName(issuer.industryCode).toLowerCase()}, працює з{' '}
        {new Date(issuer.foundedOn).toLocaleDateString('uk-UA')}.
      </p>
      <div className="fields">
        <Field label="Річна виручка, грн">
          <input value={revenue} onChange={(e) => setRevenue(e.target.value)} inputMode="decimal" required />
        </Field>
        <Field label="Цільова дохідність, %">
          <input value={targetReturn} onChange={(e) => setTargetReturn(e.target.value)} inputMode="decimal" required />
        </Field>
        <Field label="Найбільше повернення, %" hint="Від 100 до 500">
          <input value={returnCap} onChange={(e) => setReturnCap(e.target.value)} inputMode="decimal" required />
        </Field>
      </div>
      <ErrorNotice message={error} />
      <div>
        <button disabled={busy}>Розрахувати рейтинг</button>
      </div>
    </form>
  );
}
