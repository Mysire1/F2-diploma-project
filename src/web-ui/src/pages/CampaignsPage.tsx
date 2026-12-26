import { useState } from 'react';
import { useSession } from '../lib/auth';
import { formatMinor } from '../lib/money';
import type { CampaignStatus, CampaignSummary, Page } from '../lib/types';
import { useLoad } from '../lib/useLoad';

export const STATUS_LABELS: Record<CampaignStatus, string> = {
  DRAFT: 'Чернетка',
  FUNDRAISING: 'Збір коштів',
  ESCROW: 'Ескроу',
  STAGES_IN_PROGRESS: 'Виконання етапів',
  SALES: 'Продаж продукції',
  DISTRIBUTION: 'Розподіл прибутку',
  COMPLETED: 'Завершено',
  CANCELLED: 'Скасовано',
};

export function CampaignTable({ items }: { items: CampaignSummary[] }) {
  return (
    <table>
      <thead>
        <tr>
          <th>Кампанія</th>
          <th>Стан</th>
          <th className="num">Зібрано</th>
          <th className="num">Ціль</th>
          <th className="num">Ціна частки</th>
        </tr>
      </thead>
      <tbody>
        {items.map((c) => (
          <tr key={c.id}>
            <td>
              <a href={`#/campaigns/${c.id}`}>{c.title}</a>
            </td>
            <td>{STATUS_LABELS[c.status]}</td>
            <td className="num">{formatMinor(c.raisedMinor)}</td>
            <td className="num">{formatMinor(c.targetAmountMinor)}</td>
            <td className="num">{formatMinor(c.sharePriceMinor)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

export function CampaignsPage() {
  const { api } = useSession();
  const [status, setStatus] = useState<CampaignStatus | ''>('FUNDRAISING');
  const [cursor, setCursor] = useState<string | undefined>();
  const query = new URLSearchParams();
  if (status) {
    query.set('status', status);
  }
  if (cursor) {
    query.set('cursor', cursor);
  }
  const page = useLoad(() => api.get<Page<CampaignSummary>>(`/api/v1/campaigns?${query}`), [status, cursor]);

  return (
    <section>
      <h1>Кампанії</h1>
      <label className="row">
        Стан
        <select
          value={status}
          onChange={(e) => {
            setCursor(undefined);
            setStatus(e.target.value as CampaignStatus | '');
          }}
        >
          <option value="">усі</option>
          {Object.entries(STATUS_LABELS).map(([value, label]) => (
            <option key={value} value={value}>
              {label}
            </option>
          ))}
        </select>
      </label>
      {page.error && <p className="error">{page.error}</p>}
      {page.data && <CampaignTable items={page.data.items} />}
      {page.data?.items.length === 0 && <p className="muted">Кампаній немає.</p>}
      <div className="row">
        {cursor && <button onClick={() => setCursor(undefined)}>На початок</button>}
        {page.data?.nextCursor && <button onClick={() => setCursor(page.data?.nextCursor)}>Далі</button>}
      </div>
    </section>
  );
}
