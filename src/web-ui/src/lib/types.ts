export type Role = 'investor' | 'issuer' | 'verifier' | 'admin';

export type CampaignStatus =
  | 'DRAFT'
  | 'FUNDRAISING'
  | 'ESCROW'
  | 'STAGES_IN_PROGRESS'
  | 'SALES'
  | 'DISTRIBUTION'
  | 'COMPLETED'
  | 'CANCELLED';

export type ContractType = 'FORWARD' | 'REVENUE_SHARE';

export type StageStatus = 'PENDING' | 'SUBMITTED' | 'APPROVED' | 'REJECTED';

export interface WorkStage {
  id: string;
  campaignId: string;
  seq: number;
  title: string;
  trancheBp: number;
  status: StageStatus;
  verifierId?: string;
  decidedAt?: string;
}

export interface ContractTerms {
  productUnit?: string;
  productQuantityMilli?: number;
  discountBp?: number;
  revenueShareBp?: number;
  returnCapBp?: number;
}

export interface CampaignSummary {
  id: string;
  title: string;
  contractType: ContractType;
  status: CampaignStatus;
  targetAmountMinor: number;
  sharePriceMinor: number;
  raisedMinor: number;
  fundingDeadline: string;
  issuerUserId: string;
  createdAt: string;
}

export interface CampaignDetails extends CampaignSummary {
  terms: ContractTerms;
  stages: WorkStage[];
}

export interface Page<T> {
  items: T[];
  nextCursor?: string;
}

export type InvestmentStatus = 'RESERVED' | 'PAYMENT_PENDING' | 'CONFIRMED' | 'CANCELLED' | 'FAILED';

export interface Investment {
  id: string;
  campaignId: string;
  investorId: string;
  amountMinor: number;
  shares: number;
  status: InvestmentStatus;
  paymentUrl?: string;
  createdAt: string;
  updatedAt: string;
}

export interface Assessment {
  campaignId: string;
  score: number;
  ratingClass: string;
  simulation: { scenarios: number; expectedReturnBp: number; lossProbabilityBp: number };
  computedAt: string;
  stale: boolean;
}

export type Side = 'BUY' | 'SELL';
export type OrderType = 'LIMIT' | 'MARKET';
export type OrderStatus = 'NEW' | 'PARTIALLY_FILLED' | 'FILLED' | 'CANCELLED' | 'REJECTED';

export interface PriceLevel {
  priceMinor: number;
  quantity: number;
}

export interface Depth {
  bids: PriceLevel[];
  asks: PriceLevel[];
}

export interface MyOrder {
  orderId: string;
  side: Side;
  priceMinor?: number;
  quantity: number;
  remainingQuantity: number;
  status: OrderStatus;
}
