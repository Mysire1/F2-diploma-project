import { useSession } from './lib/auth';
import { useRoute } from './lib/router';
import type { Role } from './lib/types';
import { AdminPage } from './pages/AdminPage';
import { CampaignPage } from './pages/CampaignPage';
import { CampaignsPage } from './pages/CampaignsPage';
import { InstrumentPage } from './pages/InstrumentPage';
import { InvestmentPage } from './pages/InvestmentPage';
import { InvestmentsPage } from './pages/InvestmentsPage';
import { IssuerPage } from './pages/IssuerPage';
import { VerifierPage } from './pages/VerifierPage';

const LINKS: Array<{ href: string; label: string; role?: Role }> = [
  { href: '#/campaigns', label: 'Кампанії' },
  { href: '#/investments', label: 'Мої інвестиції', role: 'investor' },
  { href: '#/issuer', label: 'Емітент', role: 'issuer' },
  { href: '#/verifier', label: 'Верифікатор', role: 'verifier' },
  { href: '#/admin', label: 'Адміністратор', role: 'admin' },
];

export function App() {
  const session = useSession();
  const route = useRoute();

  if (!session.user) {
    return (
      <main className="login">
        <h1>CrowdInvest</h1>
        <p>Краудінвестинг і вторинний ринок часток малого бізнесу (демонстраційний прототип).</p>
        <button onClick={() => void session.login()}>Увійти через Keycloak</button>
      </main>
    );
  }

  return (
    <>
      <header>
        <strong>CrowdInvest</strong>
        <nav>
          {LINKS.filter((link) => !link.role || session.roles.includes(link.role)).map((link) => (
            <a key={link.href} href={link.href}>
              {link.label}
            </a>
          ))}
        </nav>
        <span className="muted">
          {session.user.profile.preferred_username} ({session.roles.join(', ') || 'без ролі'})
        </span>
        <button onClick={() => void session.logout()}>Вийти</button>
      </header>
      <main>{page(route.name, route.params)}</main>
    </>
  );
}

function page(name: string, params: Record<string, string>) {
  switch (name) {
    case 'campaigns':
      return <CampaignsPage />;
    case 'campaign':
      return <CampaignPage campaignId={params.campaignId} />;
    case 'investments':
      return <InvestmentsPage />;
    case 'investment':
      return <InvestmentPage investmentId={params.investmentId} />;
    case 'instrument':
      return <InstrumentPage instrumentId={params.instrumentId} />;
    case 'issuer':
      return <IssuerPage />;
    case 'verifier':
      return <VerifierPage />;
    case 'admin':
      return <AdminPage />;
    default:
      return <p>Сторінку не знайдено.</p>;
  }
}
