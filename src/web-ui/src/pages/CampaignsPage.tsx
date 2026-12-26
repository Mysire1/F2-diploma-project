import { useState } from 'react';
import { CampaignCard } from '../components/CampaignCard';
import { Empty, ErrorNotice, Field, PageHead } from '../components/ui';
import { useSession } from '../lib/auth';
import { STATUS_LABELS } from '../lib/labels';
import type { CampaignStatus, CampaignSummary, Page } from '../lib/types';
import { useLoad } from '../lib/useLoad';

export function CampaignsPage() {
  const { api } = useSession();
  const [status, setStatus] = useState<CampaignStatus | ''>('FUNDRAISING');
  const [cursors, setCursors] = useState<string[]>([]);
  const cursor = cursors[cursors.length - 1];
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
      <PageHead
        title="Кампанії"
        lead="Рейтинг A означає найнижчий ризик, D – найвищий."
        actions={
          <Field label="Стан">
            <select
              value={status}
              onChange={(e) => {
                setCursors([]);
                setStatus(e.target.value as CampaignStatus | '');
              }}
            >
              <option value="">Усі</option>
              {Object.entries(STATUS_LABELS).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          </Field>
        }
      />
      <ErrorNotice message={page.error} />
      <div className="grid">
        {page.data?.items.map((c) => (
          <CampaignCard key={c.id} campaign={c} />
        ))}
      </div>
      {page.data?.items.length === 0 && <Empty title="Кампаній у цьому стані немає">Оберіть інший стан.</Empty>}
      <div className="row">
        {cursors.length > 0 && (
          <button className="secondary" onClick={() => setCursors(cursors.slice(0, -1))}>
            Назад
          </button>
        )}
        {page.data?.nextCursor && (
          <button className="secondary" onClick={() => setCursors([...cursors, page.data?.nextCursor ?? ''])}>
            Далі
          </button>
        )}
      </div>
    </section>
  );
}
