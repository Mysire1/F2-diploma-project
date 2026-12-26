import { CampaignCard } from '../components/CampaignCard';
import { ErrorNotice, PageHead, Stat } from '../components/ui';
import { optional } from '../lib/api';
import { useSession } from '../lib/auth';
import { PROFILE_LABELS } from '../lib/labels';
import { formatMinor } from '../lib/money';
import type { CampaignSummary, Investment, Page, RiskProfile } from '../lib/types';
import { useLoad } from '../lib/useLoad';
import { AdminPage } from './AdminPage';
import { CampaignsPage } from './CampaignsPage';
import { IssuerPage } from './IssuerPage';
import { VerifierPage } from './VerifierPage';

export function HomePage() {
  const { roles } = useSession();
  if (roles.includes('investor')) {
    return <InvestorHome />;
  }
  if (roles.includes('issuer')) {
    return <IssuerPage />;
  }
  if (roles.includes('verifier')) {
    return <VerifierPage />;
  }
  if (roles.includes('admin')) {
    return <AdminPage />;
  }
  return <CampaignsPage />;
}

function InvestorHome() {
  const { api } = useSession();
  const profile = useLoad(
    async () => ({ value: await optional(api.get<RiskProfile>('/api/v1/risk-profile')) }),
    [],
  );
  const investments = useLoad(() => api.get<Page<Investment>>('/api/v1/investments?limit=100'), []);
  const campaigns = useLoad(() => api.get<Page<CampaignSummary>>('/api/v1/campaigns?status=FUNDRAISING&limit=6'), []);
  const items = investments.data?.items ?? [];
  const confirmed = items.filter((i) => i.status === 'CONFIRMED');
  const pending = items.filter((i) => i.status === 'RESERVED' || i.status === 'PAYMENT_PENDING');
  const known = profile.data?.value;

  return (
    <section>
      <PageHead title="Мій кабінет" />
      <ErrorNotice message={profile.error ?? investments.error ?? campaigns.error} />
      {profile.data && !known && (
        <div className="card">
          <h2>Почніть із профілю ризику</h2>
          <p className="muted">
            П'ять коротких запитань покажуть, які кампанії вам підходять. Після цього система запропонує, як розподілити
            суму.
          </p>
          <div>
            <a className="button" href="#/risk-profile">
              Пройти опитування
            </a>
          </div>
        </div>
      )}
      <div className="card stats">
        <Stat
          label="Профіль ризику"
          value={known ? PROFILE_LABELS[known.profile] : 'Не визначено'}
          hint={known && <a href="#/risk-profile">Пройти знову</a>}
        />
        <Stat label="Інвестовано" value={formatMinor(confirmed.reduce((sum, i) => sum + i.amountMinor, 0))} />
        <Stat label="Кампаній" value={new Set(confirmed.map((i) => i.campaignId)).size} />
        <Stat
          label="Очікують оплати"
          value={pending.length}
          hint={pending.length > 0 && <a href="#/investments">Переглянути</a>}
        />
      </div>
      <div className="page-head">
        <h2>Зараз збирають кошти</h2>
        <a href="#/campaigns">Усі кампанії</a>
      </div>
      <div className="grid">
        {campaigns.data?.items.map((c) => (
          <CampaignCard key={c.id} campaign={c} />
        ))}
      </div>
      {campaigns.data?.items.length === 0 && <p className="muted">Відкритих кампаній поки немає.</p>}
    </section>
  );
}
