import { useState } from 'react';
import { useSession } from '../lib/auth';
import { formatMinor } from '../lib/money';
import type { Investment, Page } from '../lib/types';
import { useLoad } from '../lib/useLoad';
import { INVESTMENT_LABELS } from './InvestmentPage';

export function InvestmentsPage() {
  const { api } = useSession();
  const [cursors, setCursors] = useState<string[]>([]);
  const cursor = cursors[cursors.length - 1];
  const page = useLoad(
    () => api.get<Page<Investment>>(`/api/v1/investments?limit=10${cursor ? `&cursor=${cursor}` : ''}`),
    [cursor],
  );

  return (
    <section>
      <h1>Мої інвестиції</h1>
      {page.error && <p className="error">{page.error}</p>}
      <table>
        <thead>
          <tr>
            <th>Дата</th>
            <th className="num">Сума</th>
            <th className="num">Частки</th>
            <th>Стан</th>
          </tr>
        </thead>
        <tbody>
          {page.data?.items.map((i) => (
            <tr key={i.id}>
              <td>
                <a href={`#/investments/${i.id}`}>{new Date(i.createdAt).toLocaleString('uk-UA')}</a>
              </td>
              <td className="num">{formatMinor(i.amountMinor)}</td>
              <td className="num">{i.shares}</td>
              <td>{INVESTMENT_LABELS[i.status]}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <div className="row">
        {cursors.length > 0 && <button onClick={() => setCursors(cursors.slice(0, -1))}>Назад</button>}
        {page.data?.nextCursor && (
          <button onClick={() => setCursors([...cursors, page.data?.nextCursor ?? ''])}>Далі</button>
        )}
      </div>
    </section>
  );
}
