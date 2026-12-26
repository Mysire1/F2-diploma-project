import type {
  CampaignStatus,
  ContractType,
  DistributionStatus,
  FactorName,
  InvestmentStatus,
  OrderStatus,
  RiskProfileType,
  Role,
  StageStatus,
} from './types';

export const ROLE_LABELS: Record<Role, string> = {
  investor: 'Інвестор',
  issuer: 'Бізнес',
  verifier: 'Верифікатор',
  admin: 'Адміністратор',
};

export const STATUS_LABELS: Record<CampaignStatus, string> = {
  DRAFT: 'Чернетка',
  FUNDRAISING: 'Збір коштів',
  ESCROW: 'Кошти на ескроу',
  STAGES_IN_PROGRESS: 'Виконання етапів',
  SALES: 'Продаж продукції',
  DISTRIBUTION: 'Розподіл прибутку',
  COMPLETED: 'Завершено',
  CANCELLED: 'Скасовано',
};

export const PIPELINE: CampaignStatus[] = [
  'DRAFT',
  'FUNDRAISING',
  'ESCROW',
  'STAGES_IN_PROGRESS',
  'SALES',
  'DISTRIBUTION',
  'COMPLETED',
];

export const CONTRACT_LABELS: Record<ContractType, string> = {
  FORWARD: 'Форвардний контракт',
  REVENUE_SHARE: 'Частка виручки',
};

export const STAGE_LABELS: Record<StageStatus, string> = {
  PENDING: 'Очікує виконання',
  SUBMITTED: 'На перевірці',
  APPROVED: 'Підтверджено',
  REJECTED: 'Відхилено',
};

export const INVESTMENT_LABELS: Record<InvestmentStatus, string> = {
  RESERVED: 'Готуємо платіж',
  PAYMENT_PENDING: 'Очікує оплати',
  CONFIRMED: 'Підтверджено',
  CANCELLED: 'Скасовано',
  FAILED: 'Платіж не пройшов',
};

export const ORDER_LABELS: Record<OrderStatus, string> = {
  NEW: 'Активна',
  PARTIALLY_FILLED: 'Виконана частково',
  FILLED: 'Виконана',
  CANCELLED: 'Скасована',
  REJECTED: 'Відхилена',
};

export const DISTRIBUTION_LABELS: Record<DistributionStatus, string> = {
  PREPARED: 'Формуємо реєстр власників',
  PAYING: 'Виплачуємо',
  COMPLETED: 'Виплачено',
  FAILED: 'Не вдалося виплатити',
};

export const FACTOR_LABELS: Record<FactorName, string> = {
  history: 'Історія бізнесу',
  size: 'Розмір бізнесу',
  industry: 'Галузь',
  weather: 'Погодні ризики',
  war: 'Воєнні ризики',
};

export const PROFILE_LABELS: Record<RiskProfileType, string> = {
  CONSERVATIVE: 'Консервативний',
  MODERATE: 'Помірний',
  AGGRESSIVE: 'Агресивний',
};
