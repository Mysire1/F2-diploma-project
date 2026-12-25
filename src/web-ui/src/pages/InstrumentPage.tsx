import { useEffect, useState, type FormEvent } from 'react';
import { describeError, newIdempotencyKey } from '../lib/api';
import { useSession } from '../lib/auth';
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
import { formatMinor, parseMinor } from '../lib/money';
import type { OrderStatus, OrderType, PriceLevel, Side } from '../lib/types';

interface OrderAccepted {
  id: string;
  side: Side;
  priceMinor?: number;
  quantity: number;
  remainingQuantity: number;
  status: OrderStatus;
}

function Levels({ title, levels }: { title: string; levels: PriceLevel[] }) {
  return (
    <div>
      <h3>{title}</h3>
      <table>
        <thead>
          <tr>
            <th className="num">Ціна</th>
            <th className="num">Кількість</th>
          </tr>
        </thead>
        <tbody>
          {levels.map((level) => (
            <tr key={level.priceMinor}>
              <td className="num">{formatMinor(level.priceMinor)}</td>
              <td className="num">{level.quantity}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function InstrumentPage({ instrumentId }: { instrumentId: string }) {
  const { api, user } = useSession();
  const [market, setMarket] = useState<MarketState>(EMPTY_MARKET);
  const [connection, setConnection] = useState('підключення…');
  const [side, setSide] = useState<Side>('BUY');
  const [type, setType] = useState<OrderType>('LIMIT');
  const [price, setPrice] = useState('');
  const [quantity, setQuantity] = useState('1');
  const [error, setError] = useState<string | null>(null);
  const token = user?.access_token;

  useEffect(() => {
    if (!token) {
      return undefined;
    }
    const socket = new WebSocket(websocketUrl(window.location, instrumentId), ['bearer', token]);
    socket.onopen = () => setConnection('онлайн');
    socket.onclose = (event) =>
      setConnection(event.code === 4401 ? 'сесія завершилась, оновіть сторінку' : 'з\u2019єднання закрито');
    socket.onmessage = (event) => {
      const message = JSON.parse(event.data as string) as MarketMessage;
      setMarket((state) => applyMessage(state, message));
    };
    return () => socket.close();
  }, [instrumentId, token]);

  const place = async (event: FormEvent) => {
    event.preventDefault();
    setError(null);
    const priceMinor = price.trim() === '' ? undefined : parseMinor(price);
    if (priceMinor === null) {
      setError('Ціна у форматі 520,00');
      return;
    }
    try {
      const accepted = await api.request<OrderAccepted>('POST', `/api/v1/instruments/${instrumentId}/orders`, {
        body: { side, type, priceMinor, quantity: Number(quantity) },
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

  return (
    <section>
      <h1>Вторинний ринок</h1>
      <p className="muted">Потік: {connection}</p>
      <div className="book">
        <Levels title="Купівля" levels={market.depth.bids} />
        <Levels title="Продаж" levels={market.depth.asks} />
      </div>
      <form onSubmit={place}>
        <div className="row">
          <select value={side} onChange={(e) => setSide(e.target.value as Side)}>
            <option value="BUY">Купити</option>
            <option value="SELL">Продати</option>
          </select>
          <select value={type} onChange={(e) => setType(e.target.value as OrderType)}>
            <option value="LIMIT">Лімітна</option>
            <option value="MARKET">Ринкова</option>
          </select>
        </div>
        <label>
          Ціна за частку, грн {type === 'MARKET' && side === 'BUY' && '(межа витрат для ринкової купівлі)'}
          <input value={price} onChange={(e) => setPrice(e.target.value)} inputMode="decimal" />
        </label>
        <label>
          Кількість
          <input value={quantity} onChange={(e) => setQuantity(e.target.value)} type="number" min={1} />
        </label>
        <button>Подати заявку</button>
        {error && <p className="error">{error}</p>}
      </form>
      <h2>Мої заявки</h2>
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
          {Object.values(market.orders).map((order) => (
            <tr key={order.orderId}>
              <td>{sideLabel(order.side)}</td>
              <td className="num">{order.priceMinor === undefined ? '—' : formatMinor(order.priceMinor)}</td>
              <td className="num">
                {order.remainingQuantity} / {order.quantity}
              </td>
              <td>{order.status}</td>
              <td>{isActive(order) && <button onClick={() => void cancel(order.orderId)}>Скасувати</button>}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <h2>Виконання</h2>
      <ul>
        {market.executions.map((e, index) => (
          <li key={`${e.orderId}-${index}`}>
            {e.status}: {e.filledQuantity} част.{e.priceMinor !== undefined && ` по ${formatMinor(e.priceMinor)}`}
          </li>
        ))}
      </ul>
    </section>
  );
}
