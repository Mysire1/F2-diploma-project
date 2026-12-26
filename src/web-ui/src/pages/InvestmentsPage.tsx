import { useState } from 'react';
import { Badge, Empty, ErrorNotice, PageHead, type Tone } from '../components/ui';
import { optional } from '../lib/api';
import { useSession } from '../lib/auth';
import { INVESTMENT_LABELS } from '../lib/labels';
import { formatMinor } from '../lib/money';
import type { CampaignDetails, Investment, InvestmentStatus, Page } from '../lib/types';
import { useLoad } from '../lib/useLoad';

const TONES: Record<InvestmentStatus, Tone> = {
  RESERVED: 'neutral',
  PAYMENT_PENDING: 'warning',
  CONFIRMED: 'ok',
  CANCELLED: 'danger',
  FAILED: 'danger',
};

export function InvestmentsPage() {
  const { api } = useSession();
  const [cursors, setCursors] = useState<string[]>([]);
  const cursor = cursors[cursors.length - 1];
  const page = useLoad(async () => {
    const list = await api.get<Page<Investment>>(`/api/v1/investments?limit=10${cursor ? `&cursor=${cursor}` : ''}`);
    const ids = [...new Set(list.items.map((i) => i.campaignId))];
    const campaigns = await Promise.all(
      ids.map((id) => optional(api.get<CampaignDetails>(`/api/v1/campaigns/${id}`))),
    );
    const titles = Object.fromEntries(ids.map((id, index) => [id, campaigns[index]?.title ?? 'Кампанія']));
    return { ...list, titles };
  }, [cursor]);

  return (
    <section>
      <PageHead title="Мої інвестиції" />
      <ErrorNotice message={page.error} />
      {page.data?.items.length === 0 && (
        <Empty title="Інвестицій поки немає">
          <a href="#/campaigns">Обрати кампанію</a>
        </Empty>
      )}
      {page.data && page.data.items.length > 0 && (
        <div className="card table-wrap">
          <table>
            <thead>
              <tr>
                <th>Кампанія</th>
                <th>Дата</th>
                <th className="num">Сума</th>
                <th className="num">Частки</th>
                <th>Стан</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {page.data.items.map((i) => (
                <tr key={i.id}>
                  <td>
                    <a href={`#/campaigns/${i.campaignId}`}>{page.data?.titles[i.campaignId]}</a>
                  </td>
                  <td>{new Date(i.createdAt).toLocaleDateString('uk-UA')}</td>
                  <td className="num">{formatMinor(i.amountMinor)}</td>
                  <td className="num">{i.shares}</td>
                  <td>
                    <Badge tone={TONES[i.status]}>{INVESTMENT_LABELS[i.status]}</Badge>
                  </td>
                  <td>
                    <a href={`#/investments/${i.id}`}>{i.status === 'PAYMENT_PENDING' ? 'Оплатити' : 'Деталі'}</a>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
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
