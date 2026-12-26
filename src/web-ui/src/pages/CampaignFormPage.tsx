import { useState, type FormEvent } from 'react';
import { ErrorNotice, Field, Loading, Notice, PageHead } from '../components/ui';
import { describeError } from '../lib/api';
import { useSession } from '../lib/auth';
import { INDUSTRIES, industryName, regionName, REGIONS, verifierDirectory } from '../lib/directory';
import { formatBp, parseMinor } from '../lib/money';
import { navigate } from '../lib/router';
import type { CampaignDetails, CampaignSummary, ContractType, IssuerProfile, Page } from '../lib/types';
import { useLoad } from '../lib/useLoad';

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

const FULL_BP = 10_000;

export function percentToBp(text: string): number | null {
  return parseMinor(text);
}

export function trancheTotalBp(stages: StageDraft[]): number {
  return stages.reduce((sum, stage) => sum + (percentToBp(stage.tranchePercent) ?? 0), 0);
}

export function parseQuantityMilli(text: string): number | null {
  const match = /^(\d{1,9})(?:[.,](\d{1,3}))?$/.exec(text.replace(/\s/g, ''));
  return match ? Number(match[1]) * 1000 + Number((match[2] ?? '').padEnd(3, '0')) : null;
}

export function buildCampaignRequest(form: CampaignForm): { request?: object; error?: string } {
  const target = parseMinor(form.target);
  const sharePrice = parseMinor(form.sharePrice);
  if (!target || !sharePrice) {
    return { error: 'Введіть суми числом, наприклад 500 000 або 500 000,50' };
  }
  if (target % sharePrice !== 0) {
    return { error: 'Цільова сума має ділитися на ціну частки без залишку' };
  }
  const stages = form.stages.map((s) => ({
    title: s.title.trim(),
    trancheBp: percentToBp(s.tranchePercent),
    verifierId: s.verifierId.trim(),
  }));
  if (stages.some((s) => !s.trancheBp)) {
    return { error: 'Вкажіть частку коштів для кожного етапу, наприклад 30 або 12,5' };
  }
  if (trancheTotalBp(form.stages) !== FULL_BP) {
    return { error: `Сума часток етапів має дорівнювати 100 %, зараз ${formatBp(trancheTotalBp(form.stages))}` };
  }
  const quantity = parseQuantityMilli(form.productQuantity);
  const discount = percentToBp(form.discountPercent);
  const revenueShare = percentToBp(form.revenueSharePercent);
  const returnCap = percentToBp(form.returnCapPercent);
  if (form.contractType === 'FORWARD' ? quantity === null || discount === null : revenueShare === null || returnCap === null) {
    return { error: 'Заповніть умови контракту числами' };
  }
  const terms =
    form.contractType === 'FORWARD'
      ? { productUnit: form.productUnit, productQuantityMilli: quantity, discountBp: discount }
      : { revenueShareBp: revenueShare, returnCapBp: returnCap };
  return {
    request: {
      title: form.title.trim(),
      contractType: form.contractType,
      targetAmountMinor: target,
      sharePriceMinor: sharePrice,
      fundingDeadline: new Date(`${form.deadline}T23:59:59Z`).toISOString(),
      terms,
      issuer: {
        legalName: form.legalName.trim(),
        regionCode: form.regionCode,
        industryCode: form.industryCode,
        foundedOn: form.foundedOn,
      },
      stages,
    },
  };
}

function emptyForm(issuer: IssuerProfile | undefined): CampaignForm {
  return {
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
    legalName: issuer?.legalName ?? '',
    regionCode: issuer?.regionCode ?? '',
    industryCode: issuer?.industryCode ?? '',
    foundedOn: issuer?.foundedOn ?? '',
    stages: [{ title: '', tranchePercent: '100', verifierId: verifierDirectory()[0]?.id ?? '' }],
  };
}

export function CampaignFormPage() {
  const { api, subject } = useSession();
  const campaigns = useLoad(() => api.get<Page<CampaignSummary>>('/api/v1/campaigns?limit=100'), []);
  if (campaigns.error) {
    return <ErrorNotice message={campaigns.error} />;
  }
  if (!campaigns.data) {
    return <Loading />;
  }
  return <CampaignEditor issuer={campaigns.data.items.find((c) => c.issuerUserId === subject)?.issuer} />;
}

function CampaignEditor({ issuer }: { issuer: IssuerProfile | undefined }) {
  const { api } = useSession();
  const [form, setForm] = useState<CampaignForm>(() => emptyForm(issuer));
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const verifiers = verifierDirectory();
  const total = trancheTotalBp(form.stages);
  const set = (patch: Partial<CampaignForm>) => setForm({ ...form, ...patch });
  const setStage = (index: number, patch: Partial<StageDraft>) =>
    set({ stages: form.stages.map((s, i) => (i === index ? { ...s, ...patch } : s)) });

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    const built = buildCampaignRequest(form);
    if (!built.request) {
      setError(built.error ?? 'Перевірте дані форми');
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const created = await api.request<CampaignDetails>('POST', '/api/v1/campaigns', { body: built.request });
      navigate(`/campaigns/${created.id}`);
    } catch (e) {
      setError(describeError(e));
      setBusy(false);
    }
  };

  return (
    <section>
      <PageHead title="Нова кампанія" lead="Після створення кампанію перевірить адміністратор, і лише тоді її побачать інвестори." />
      <form onSubmit={submit}>
        <fieldset className="card">
          <legend>Бізнес</legend>
          {issuer && (
            <Notice tone="neutral">Дані бізнесу взято з вашої першої кампанії, змінити їх тут не можна.</Notice>
          )}
          <div className="fields">
            <Field label="Назва компанії">
              <input
                value={form.legalName}
                onChange={(e) => set({ legalName: e.target.value })}
                disabled={!!issuer}
                maxLength={255}
                placeholder="ФГ «Колос»"
                required
              />
            </Field>
            <Field label="Регіон" hint="Впливає на рейтинг: враховуються воєнні та погодні ризики.">
              <select value={form.regionCode} onChange={(e) => set({ regionCode: e.target.value })} disabled={!!issuer} required>
                <option value="">Оберіть регіон</option>
                {issuer && !REGIONS[issuer.regionCode] && <option value={issuer.regionCode}>{regionName(issuer.regionCode)}</option>}
                {Object.entries(REGIONS).map(([code, name]) => (
                  <option key={code} value={code}>
                    {name}
                  </option>
                ))}
              </select>
            </Field>
            <Field label="Вид діяльності">
              <select
                value={form.industryCode}
                onChange={(e) => set({ industryCode: e.target.value })}
                disabled={!!issuer}
                required
              >
                <option value="">Оберіть діяльність</option>
                {issuer && !INDUSTRIES[issuer.industryCode] && (
                  <option value={issuer.industryCode}>{industryName(issuer.industryCode)}</option>
                )}
                {Object.entries(INDUSTRIES).map(([code, name]) => (
                  <option key={code} value={code}>
                    {name} ({code})
                  </option>
                ))}
              </select>
            </Field>
            <Field label="Дата заснування">
              <input
                type="date"
                value={form.foundedOn}
                onChange={(e) => set({ foundedOn: e.target.value })}
                disabled={!!issuer}
                required
              />
            </Field>
          </div>
        </fieldset>
        <fieldset className="card">
          <legend>Збір коштів</legend>
          <Field label="Назва кампанії">
            <input
              value={form.title}
              onChange={(e) => set({ title: e.target.value })}
              maxLength={200}
              placeholder="Врожай озимої пшениці 2027"
              required
            />
          </Field>
          <div className="fields">
            <Field label="Потрібна сума, грн" hint="Від 1 000 до 100 000 000 грн">
              <input value={form.target} onChange={(e) => set({ target: e.target.value })} inputMode="decimal" required />
            </Field>
            <Field label="Ціна однієї частки, грн" hint="Сума має ділитися на неї без залишку">
              <input value={form.sharePrice} onChange={(e) => set({ sharePrice: e.target.value })} inputMode="decimal" required />
            </Field>
            <Field label="Збирати до" hint="Не довше року">
              <input type="date" value={form.deadline} onChange={(e) => set({ deadline: e.target.value })} required />
            </Field>
          </div>
        </fieldset>
        <fieldset className="card">
          <legend>Що отримає інвестор</legend>
          <div className="segmented">
            <button
              type="button"
              aria-pressed={form.contractType === 'FORWARD'}
              onClick={() => set({ contractType: 'FORWARD' })}
            >
              Продукцію зі знижкою
            </button>
            <button
              type="button"
              aria-pressed={form.contractType === 'REVENUE_SHARE'}
              onClick={() => set({ contractType: 'REVENUE_SHARE' })}
            >
              Частку виручки
            </button>
          </div>
          {form.contractType === 'FORWARD' ? (
            <div className="fields">
              <Field label="Кількість продукції">
                <input
                  value={form.productQuantity}
                  onChange={(e) => set({ productQuantity: e.target.value })}
                  inputMode="decimal"
                  required
                />
              </Field>
              <Field label="Одиниця">
                <input value={form.productUnit} onChange={(e) => set({ productUnit: e.target.value })} maxLength={16} required />
              </Field>
              <Field label="Знижка, %">
                <input
                  value={form.discountPercent}
                  onChange={(e) => set({ discountPercent: e.target.value })}
                  inputMode="decimal"
                  required
                />
              </Field>
            </div>
          ) : (
            <div className="fields">
              <Field label="Частка виручки, %">
                <input
                  value={form.revenueSharePercent}
                  onChange={(e) => set({ revenueSharePercent: e.target.value })}
                  inputMode="decimal"
                  required
                />
              </Field>
              <Field label="Найбільше повернення, % від вкладеного" hint="Від 100 до 500, наприклад 150">
                <input
                  value={form.returnCapPercent}
                  onChange={(e) => set({ returnCapPercent: e.target.value })}
                  inputMode="decimal"
                  required
                />
              </Field>
            </div>
          )}
        </fieldset>
        <fieldset className="card">
          <legend>Етапи робіт</legend>
          <p className="muted">
            Кошти надходитимуть частинами: щойно верифікатор підтвердить етап, ви отримаєте його частку.
          </p>
          {form.stages.map((stage, index) => (
            <div className="stage-editor" key={index}>
              <Field label={`Етап ${index + 1}`}>
                <input value={stage.title} onChange={(e) => setStage(index, { title: e.target.value })} maxLength={200} required />
              </Field>
              <Field label="Частка, %">
                <input
                  value={stage.tranchePercent}
                  onChange={(e) => setStage(index, { tranchePercent: e.target.value })}
                  inputMode="decimal"
                  required
                />
              </Field>
              <Field label="Верифікатор">
                {verifiers.length > 0 ? (
                  <select value={stage.verifierId} onChange={(e) => setStage(index, { verifierId: e.target.value })} required>
                    {verifiers.map((v) => (
                      <option key={v.id} value={v.id}>
                        {v.name}
                      </option>
                    ))}
                  </select>
                ) : (
                  <input
                    value={stage.verifierId}
                    onChange={(e) => setStage(index, { verifierId: e.target.value })}
                    placeholder="ID верифікатора"
                    required
                  />
                )}
              </Field>
              <button
                type="button"
                className="danger"
                disabled={form.stages.length === 1}
                onClick={() => set({ stages: form.stages.filter((_, i) => i !== index) })}
              >
                Прибрати
              </button>
            </div>
          ))}
          <div className="row">
            <button
              type="button"
              className="secondary"
              disabled={form.stages.length >= 10}
              onClick={() =>
                set({
                  stages: [...form.stages, { title: '', tranchePercent: '', verifierId: verifiers[0]?.id ?? '' }],
                })
              }
            >
              Додати етап
            </button>
            <span className={total === FULL_BP ? 'muted' : 'badge badge-warning'}>Разом {formatBp(total)} зі 100 %</span>
          </div>
        </fieldset>
        <ErrorNotice message={error} />
        <div className="row">
          <button disabled={busy}>Створити кампанію</button>
          <a href="#/issuer">Скасувати</a>
        </div>
      </form>
    </section>
  );
}
