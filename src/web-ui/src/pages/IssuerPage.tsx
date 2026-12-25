import { useState, type FormEvent } from 'react';
import { describeError } from '../lib/api';
import { useSession } from '../lib/auth';
import { parseMinor } from '../lib/money';
import { navigate } from '../lib/router';
import type { CampaignDetails, CampaignSummary, ContractType, Page } from '../lib/types';
import { useLoad } from '../lib/useLoad';
import { CampaignTable } from './CampaignsPage';

interface StageDraft {
  title: string;
  tranchePercent: string;
  verifierId: string;
}

export interface CampaignForm {
  title: string;
  contractType: ContractType;
  target: string;
  sharePrice: string;
  deadline: string;
  productUnit: string;
  productQuantity: string;
  discountPercent: string;
  revenueSharePercent: string;
  returnCapPercent: string;
  legalName: string;
  regionCode: string;
  industryCode: string;
  foundedOn: string;
  stages: StageDraft[];
}

export function percentToBp(text: string): number | null {
  const minor = parseMinor(text);
  return minor === null ? null : minor;
}

export function buildCampaignRequest(form: CampaignForm): { request?: object; error?: string } {
  const target = parseMinor(form.target);
  const sharePrice = parseMinor(form.sharePrice);
  if (target === null || sharePrice === null) {
    return { error: 'Суми вводяться у форматі 10000,00' };
  }
  const stages = form.stages.map((s) => ({
    title: s.title,
    trancheBp: percentToBp(s.tranchePercent),
    verifierId: s.verifierId.trim(),
  }));
  if (stages.some((s) => s.trancheBp === null)) {
    return { error: 'Транш етапу вводиться у відсотках, наприклад 30 або 12,5' };
  }
  const terms =
    form.contractType === 'FORWARD'
      ? {
          productUnit: form.productUnit,
          productQuantityMilli: Math.round(Number(form.productQuantity.replace(',', '.')) * 1000),
          discountBp: percentToBp(form.discountPercent),
        }
      : { revenueShareBp: percentToBp(form.revenueSharePercent), returnCapBp: percentToBp(form.returnCapPercent) };
  return {
    request: {
      title: form.title,
      contractType: form.contractType,
      targetAmountMinor: target,
      sharePriceMinor: sharePrice,
      fundingDeadline: new Date(`${form.deadline}T23:59:59Z`).toISOString(),
      terms,
      issuer: {
        legalName: form.legalName,
        regionCode: form.regionCode,
        industryCode: form.industryCode,
        foundedOn: form.foundedOn,
      },
      stages,
    },
  };
}

const EMPTY_FORM: CampaignForm = {
  title: '',
  contractType: 'FORWARD',
  target: '',
  sharePrice: '',
  deadline: '',
  productUnit: 'кг',
  productQuantity: '',
  discountPercent: '',
  revenueSharePercent: '',
  returnCapPercent: '',
  legalName: '',
  regionCode: 'UA-',
  industryCode: '',
  foundedOn: '',
  stages: [{ title: '', tranchePercent: '100', verifierId: '' }],
};

export function IssuerPage() {
  const { api, subject } = useSession();
  const [form, setForm] = useState<CampaignForm>(EMPTY_FORM);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const campaigns = useLoad(() => api.get<Page<CampaignSummary>>('/api/v1/campaigns?limit=50'), []);
  const mine = campaigns.data?.items.filter((c) => c.issuerUserId === subject) ?? [];
  const inStages = mine.filter((c) => c.status === 'ESCROW' || c.status === 'STAGES_IN_PROGRESS');
  const set = (patch: Partial<CampaignForm>) => setForm({ ...form, ...patch });
  const setStage = (index: number, patch: Partial<StageDraft>) =>
    set({ stages: form.stages.map((s, i) => (i === index ? { ...s, ...patch } : s)) });

  const submitCampaign = async (event: FormEvent) => {
    event.preventDefault();
    setError(null);
    const built = buildCampaignRequest(form);
    if (!built.request) {
      setError(built.error ?? 'Некоректні дані');
      return;
    }
    try {
      const created = await api.request<CampaignDetails>('POST', '/api/v1/campaigns', { body: built.request });
      navigate(`/campaigns/${created.id}`);
    } catch (e) {
      setError(describeError(e));
    }
  };

  const submitStage = async (campaignId: string) => {
    setMessage(null);
    try {
      const details = await api.get<CampaignDetails>(`/api/v1/campaigns/${campaignId}`);
      const next = details.stages.find((s) => s.status === 'PENDING' || s.status === 'REJECTED');
      if (!next) {
        setMessage('Немає етапів для подання');
        return;
      }
      await api.request('PUT', `/api/v1/campaigns/${campaignId}/stages/${next.id}/submission`);
      setMessage(`Етап «${next.title}» подано на перевірку`);
      campaigns.reload();
    } catch (e) {
      setMessage(describeError(e));
    }
  };

  return (
    <section>
      <h1>Кабінет емітента</h1>
      <h2>Мої кампанії</h2>
      {campaigns.error && <p className="error">{campaigns.error}</p>}
      <CampaignTable items={mine} />
      {inStages.map((c) => (
        <p key={c.id} className="row">
          {c.title}: <button onClick={() => void submitStage(c.id)}>Подати наступний етап</button>
        </p>
      ))}
      {message && <p>{message}</p>}
      <h2>Нова кампанія</h2>
      <form onSubmit={submitCampaign}>
        <label>
          Назва
          <input value={form.title} onChange={(e) => set({ title: e.target.value })} required maxLength={200} />
        </label>
        <label>
          Тип контракту
          <select value={form.contractType} onChange={(e) => set({ contractType: e.target.value as ContractType })}>
            <option value="FORWARD">Форвардний контракт на продукцію</option>
            <option value="REVENUE_SHARE">Частка виручки</option>
          </select>
        </label>
        <div className="row">
          <label>
            Цільова сума, грн
            <input value={form.target} onChange={(e) => set({ target: e.target.value })} required />
          </label>
          <label>
            Ціна частки, грн
            <input value={form.sharePrice} onChange={(e) => set({ sharePrice: e.target.value })} required />
          </label>
          <label>
            Збір до
            <input type="date" value={form.deadline} onChange={(e) => set({ deadline: e.target.value })} required />
          </label>
        </div>
        {form.contractType === 'FORWARD' ? (
          <div className="row">
            <label>
              Одиниця
              <input value={form.productUnit} onChange={(e) => set({ productUnit: e.target.value })} />
            </label>
            <label>
              Кількість продукції
              <input value={form.productQuantity} onChange={(e) => set({ productQuantity: e.target.value })} />
            </label>
            <label>
              Знижка, %
              <input value={form.discountPercent} onChange={(e) => set({ discountPercent: e.target.value })} />
            </label>
          </div>
        ) : (
          <div className="row">
            <label>
              Частка виручки, %
              <input
                value={form.revenueSharePercent}
                onChange={(e) => set({ revenueSharePercent: e.target.value })}
              />
            </label>
            <label>
              Обмеження повернення, %
              <input value={form.returnCapPercent} onChange={(e) => set({ returnCapPercent: e.target.value })} />
            </label>
          </div>
        )}
        <fieldset>
          <legend>Емітент</legend>
          <input placeholder="Назва юрособи" value={form.legalName} onChange={(e) => set({ legalName: e.target.value })} />
          <div className="row">
            <input placeholder="UA-NN" value={form.regionCode} onChange={(e) => set({ regionCode: e.target.value })} />
            <input placeholder="КВЕД" value={form.industryCode} onChange={(e) => set({ industryCode: e.target.value })} />
            <input type="date" value={form.foundedOn} onChange={(e) => set({ foundedOn: e.target.value })} />
          </div>
        </fieldset>
        <fieldset>
          <legend>Етапи робіт (сума траншів 100 %)</legend>
          {form.stages.map((stage, index) => (
            <div className="row" key={index}>
              <input placeholder="Етап" value={stage.title} onChange={(e) => setStage(index, { title: e.target.value })} />
              <input
                placeholder="%"
                size={5}
                value={stage.tranchePercent}
                onChange={(e) => setStage(index, { tranchePercent: e.target.value })}
              />
              <input
                placeholder="ID верифікатора"
                value={stage.verifierId}
                onChange={(e) => setStage(index, { verifierId: e.target.value })}
              />
            </div>
          ))}
          <button
            type="button"
            onClick={() => set({ stages: [...form.stages, { title: '', tranchePercent: '', verifierId: '' }] })}
          >
            Додати етап
          </button>
        </fieldset>
        <button>Створити кампанію</button>
        {error && <p className="error">{error}</p>}
      </form>
    </section>
  );
}
