import { useEffect, useState, type FormEvent } from 'react';
import { Badge, Empty, ErrorNotice, Field, PageHead } from '../components/ui';
import { describeError, newIdempotencyKey } from '../lib/api';
import { useSession } from '../lib/auth';
import { ORDER_LABELS } from '../lib/labels';
import {
  addPlacedOrder,
  applyMessage,
  EMPTY_MARKET,
  isActive,
  sideLabel,
  websocketUrl,
  type MarketMessage,
  type MarketState,
} from '../lib/market';
import { formatMinor, minorToInput, parseMinor } from '../lib/money';
import type { CampaignDetails, OrderStatus, OrderType, PriceLevel, Side } from '../lib/types';
import { useLoad } from '../lib/useLoad';

interface OrderAccepted {
  id: string;
  side: Side;
  priceMinor?: number;
  quantity: number;
  remainingQuantity: number;
  status: OrderStatus;
}

function Levels({
  title,
  kind,
  levels,
  onPick,
}: {
  title: string;
  kind: 'bids' | 'asks';
  levels: PriceLevel[];
  onPick: (level: PriceLevel) => void;
}) {
  const max = Math.max(1, ...levels.map((level) => level.quantity));
  return (
    <div className={kind}>
      <h3>{title}</h3>
      {levels.length === 0 && <p className="muted">Заявок немає</p>}
      {levels.map((level) => (
        <button type="button" className="level" key={level.priceMinor} onClick={() => onPick(level)}>
          <i style={{ width: `${Math.round((level.quantity * 100) / max)}%` }} />
          <span>{formatMinor(level.priceMinor)}</span>
          <span>{level.quantity}</span>
        </button>
      ))}
    </div>
  );
}

export function InstrumentPage({ instrumentId }: { instrumentId: string }) {
  const { api, user } = useSession();
  const campaign = useLoad(() => api.get<CampaignDetails>(`/api/v1/campaigns/${instrumentId}`), [instrumentId]);
  const [market, setMarket] = useState<MarketState>(EMPTY_MARKET);
  const [connection, setConnection] = useState<'connecting' | 'online' | 'closed'>('connecting');
  const [side, setSide] = useState<Side>('BUY');
  const [type, setType] = useState<OrderType>('LIMIT');
  const [price, setPrice] = useState('');
  const [quantity, setQuantity] = useState('1');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const token = user?.access_token;

  useEffect(() => {
    if (!token) {
      return undefined;
    }
    let active = true;
    const socket = new WebSocket(websocketUrl(window.location, instrumentId), ['bearer', token]);
    socket.onopen = () => active && setConnection('online');
    socket.onclose = () => active && setConnection('closed');
    socket.onmessage = (event) => {
      if (active) {
        const message = JSON.parse(event.data as string) as MarketMessage;
        setMarket((state) => applyMessage(state, message));
      }
    };
    return () => {
      active = false;
      socket.close();
    };
  }, [instrumentId, token]);

  const needsPrice = type === 'LIMIT' || side === 'BUY';
  const priceMinor = needsPrice ? parseMinor(price) : undefined;
  const count = Number(quantity);

  const place = async (event: FormEvent) => {
    event.preventDefault();
    setError(null);
    if (priceMinor === null) {
      setError('Введіть ціну, наприклад 520 або 520,50');
      return;
    }
    setBusy(true);
    try {
      const accepted = await api.request<OrderAccepted>('POST', `/api/v1/instruments/${instrumentId}/orders`, {
        body: { side, type, priceMinor, quantity: count },
        idempotencyKey: newIdempotencyKey(),
      });
      setMarket((state) =>
        addPlacedOrder(state, {
          orderId: accepted.id,
          side: accepted.side,
          priceMinor: accepted.priceMinor,
          quantity: accepted.quantity,
          remainingQuantity: accepted.remainingQuantity,
          status: accepted.status,
        }),
      );
    } catch (e) {
      setError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  const cancel = async (orderId: string) => {
    setError(null);
    try {
      await api.request('DELETE', `/api/v1/instruments/${instrumentId}/orders/${orderId}`);
    } catch (e) {
      setError(describeError(e));
    }
  };

  const pick = (counterSide: Side) => (level: PriceLevel) => {
    setSide(counterSide);
    setType('LIMIT');
    setPrice(minorToInput(level.priceMinor));
  };

  const orders = Object.values(market.orders).sort((a, b) => b.orderId.localeCompare(a.orderId));
  return (
    <section>
      <PageHead
        title={campaign.data?.title ?? 'Вторинний ринок'}
        lead={
          <>
            Торгівля частками. <a href={`#/campaigns/${instrumentId}`}>Про кампанію</a>
          </>
        }
        actions={
          <Badge tone={connection === 'online' ? 'ok' : connection === 'closed' ? 'danger' : 'neutral'}>
            {connection === 'online' ? 'Оновлюється наживо' : connection === 'closed' ? 'З\u2019єднання втрачено' : 'Підключення…'}
          </Badge>
        }
      />
      <div className="two-columns">
        <div className="stack">
          <div className="card">
            <h2>Біржовий стакан</h2>
            <div className="book">
              <Levels title="Купують" kind="bids" levels={market.depth.bids} onPick={pick('SELL')} />
              <Levels title="Продають" kind="asks" levels={market.depth.asks} onPick={pick('BUY')} />
            </div>
            <p className="muted">Ціна за частку і кількість. Натисніть рядок, щоб підставити ціну в заявку.</p>
          </div>
          <div className="card">
            <h2>Мої заявки</h2>
            {orders.length === 0 && <Empty title="Активних заявок немає" />}
            {orders.length > 0 && (
              <div className="table-wrap">
                <table>
                  <thead>
                    <tr>
                      <th>Напрям</th>
                      <th className="num">Ціна</th>
                      <th className="num">Залишок</th>
                      <th>Стан</th>
                      <th />
                    </tr>
                  </thead>
                  <tbody>
                    {orders.map((order) => (
                      <tr key={order.orderId}>
                        <td>{sideLabel(order.side)}</td>
                        <td className="num">
                          {order.priceMinor === undefined ? 'Ринкова' : formatMinor(order.priceMinor)}
                        </td>
                        <td className="num">
                          {order.remainingQuantity} з {order.quantity}
                        </td>
                        <td>{ORDER_LABELS[order.status]}</td>
                        <td>
                          {isActive(order) && (
                            <button className="danger" onClick={() => void cancel(order.orderId)}>
                              Скасувати
                            </button>
                          )}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>
          {market.executions.length > 0 && (
            <div className="card">
              <h2>Останні події</h2>
              <ul>
                {market.executions.map((e, index) => (
                  <li key={`${e.orderId}-${index}`}>
                    {ORDER_LABELS[e.status]}
                    {e.filledQuantity > 0 && `: ${e.filledQuantity} част.`}
                    {e.priceMinor !== undefined && ` по ${formatMinor(e.priceMinor)}`}
                  </li>
                ))}
              </ul>
            </div>
          )}
        </div>
        <aside className="side">
          <form className="card" onSubmit={place}>
            <h2>Нова заявка</h2>
            <div className="segmented">
              <button type="button" aria-pressed={side === 'BUY'} onClick={() => setSide('BUY')}>
                Купити
              </button>
              <button type="button" aria-pressed={side === 'SELL'} onClick={() => setSide('SELL')}>
                Продати
              </button>
            </div>
            <Field
              label="Тип заявки"
              hint={type === 'LIMIT' ? 'За вашою ціною або кращою.' : 'Одразу за найкращою доступною ціною.'}
            >
              <select value={type} onChange={(e) => setType(e.target.value as OrderType)}>
                <option value="LIMIT">Лімітна</option>
                <option value="MARKET">Ринкова</option>
              </select>
            </Field>
            {needsPrice && (
              <Field label={type === 'LIMIT' ? 'Ціна за частку, грн' : 'Найвища прийнятна ціна, грн'}>
                <input value={price} onChange={(e) => setPrice(e.target.value)} inputMode="decimal" required />
              </Field>
            )}
            <Field label="Кількість часток">
              <input value={quantity} onChange={(e) => setQuantity(e.target.value)} type="number" min={1} required />
            </Field>
            {priceMinor && Number.isInteger(count) && count > 0 ? (
              <p className="muted">Разом {formatMinor(priceMinor * count)}</p>
            ) : null}
            <button disabled={busy}>{side === 'BUY' ? 'Купити' : 'Продати'}</button>
            <ErrorNotice message={error} />
          </form>
        </aside>
      </div>
    </section>
  );
}
