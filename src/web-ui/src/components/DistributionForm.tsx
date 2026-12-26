import { useState, type FormEvent } from 'react';
import { describeError, newIdempotencyKey } from '../lib/api';
import { useSession } from '../lib/auth';
import { parseMinor } from '../lib/money';
import { navigate } from '../lib/router';
import type { Distribution } from '../lib/types';
import { ErrorNotice, Field } from './ui';

export function DistributionForm({ campaignId }: { campaignId: string }) {
  const { api } = useSession();
  const today = new Date().toISOString().slice(0, 10);
  const [amount, setAmount] = useState('');
  const [recordDate, setRecordDate] = useState(today);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [key] = useState(newIdempotencyKey);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    const amountMinor = parseMinor(amount);
    if (!amountMinor) {
      setError('Введіть суму прибутку, наприклад 150 000');
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const created = await api.request<Distribution>('POST', `/api/v1/campaigns/${campaignId}/distributions`, {
        body: { amountMinor, recordDate },
        idempotencyKey: key,
      });
      navigate(`/distributions/${created.id}`);
    } catch (e) {
      setError(describeError(e));
      setBusy(false);
    }
  };

  return (
    <form onSubmit={submit}>
      <div className="fields">
        <Field label="Прибуток до розподілу, грн">
          <input value={amount} onChange={(e) => setAmount(e.target.value)} inputMode="decimal" required />
        </Field>
        <Field label="Дата фіксації власників" hint="Виплату отримають власники часток на кінець цього дня.">
          <input type="date" max={today} value={recordDate} onChange={(e) => setRecordDate(e.target.value)} required />
        </Field>
      </div>
      <ErrorNotice message={error} />
      <div>
        <button disabled={busy}>Розподілити прибуток</button>
      </div>
    </form>
  );
}
