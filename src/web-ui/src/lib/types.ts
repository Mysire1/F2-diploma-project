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

export interface IssuerProfile {
  legalName: string;
  regionCode: string;
  industryCode: string;
  foundedOn: string;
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
  issuer: IssuerProfile;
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

export type RatingClass = 'A' | 'B' | 'C' | 'D';

export type FactorName = 'history' | 'size' | 'industry' | 'weather' | 'war';

export interface RegionRisk {
  regionCode: string;
  adverseWeatherProbabilityBp: number;
  minedAreaShareBp: number;
  distanceToCombatZoneKm: number;
}

export interface Assessment {
  campaignId: string;
  score: number;
  ratingClass: RatingClass;
  factors: Array<{ name: FactorName; score: number; weightBp: number }>;
  simulation: {
    scenarios: number;
    expectedReturnBp: number;
    lossProbabilityBp: number;
    valueAtRisk95Bp: number;
  };
  regionRisk?: RegionRisk;
  computedAt: string;
  stale: boolean;
}

export type RiskProfileType = 'CONSERVATIVE' | 'MODERATE' | 'AGGRESSIVE';

export interface RiskProfile {
  profile: RiskProfileType;
  score: number;
  questionnaireVersion: number;
  answeredAt: string;
}

export interface RiskQuestionnaire {
  version: number;
  questions: Array<{ id: string; text: string; options: Array<{ value: number; text: string }> }>;
}

export interface PortfolioAllocation {
  campaignId: string;
  title?: string;
  ratingClass: RatingClass;
  score: number;
  sharePriceMinor: number;
  shares: number;
  amountMinor: number;
}

export interface PortfolioProposal {
  profile: RiskProfileType;
  amountMinor: number;
  allocatedMinor: number;
  allocations: PortfolioAllocation[];
}

export type DistributionStatus = 'PREPARED' | 'PAYING' | 'COMPLETED' | 'FAILED';

export interface Distribution {
  id: string;
  campaignId: string;
  amountMinor: number;
  recordDate: string;
  status: DistributionStatus;
  totalShares: number;
  holders: number;
  paidMinor: number;
  createdAt: string;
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
