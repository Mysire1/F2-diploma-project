import type { Depth, MyOrder, OrderStatus, Side } from './types';

export interface MarketState {
  depth: Depth;
  orders: Record<string, MyOrder>;
  executions: Array<{ orderId: string; filledQuantity: number; priceMinor?: number; status: OrderStatus }>;
}

export const EMPTY_MARKET: MarketState = { depth: { bids: [], asks: [] }, orders: {}, executions: [] };

export type MarketMessage =
  | { type: 'SNAPSHOT'; orders: MyOrder[]; depth: Depth }
  | { type: 'DEPTH'; depth: Depth }
  | { type: 'EXECUTION'; orderId: string; filledQuantity: number; priceMinor?: number; status: OrderStatus };

const MAX_EXECUTIONS = 50;

export function applyMessage(state: MarketState, message: MarketMessage): MarketState {
  switch (message.type) {
    case 'SNAPSHOT':
      return {
        depth: message.depth,
        orders: Object.fromEntries(message.orders.map((order) => [order.orderId, order])),
        executions: state.executions,
      };
    case 'DEPTH':
      return { ...state, depth: message.depth };
    case 'EXECUTION': {
      const known = state.orders[message.orderId];
      const orders = { ...state.orders };
      if (known) {
        const remainingQuantity = Math.max(0, known.remainingQuantity - message.filledQuantity);
        orders[message.orderId] = { ...known, remainingQuantity, status: message.status };
      }
      const execution = {
        orderId: message.orderId,
        filledQuantity: message.filledQuantity,
        priceMinor: message.priceMinor,
        status: message.status,
      };
      return { ...state, orders, executions: [execution, ...state.executions].slice(0, MAX_EXECUTIONS) };
    }
  }
}

export function addPlacedOrder(state: MarketState, order: MyOrder): MarketState {
  return { ...state, orders: { ...state.orders, [order.orderId]: order } };
}

export function isActive(order: MyOrder): boolean {
  return order.status === 'NEW' || order.status === 'PARTIALLY_FILLED';
}

export function sideLabel(side: Side): string {
  return side === 'BUY' ? 'Купівля' : 'Продаж';
}

export function websocketUrl(location: Location, instrumentId: string): string {
  const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
  return `${scheme}://${location.host}/ws/v1/instruments/${instrumentId}/executions`;
}
