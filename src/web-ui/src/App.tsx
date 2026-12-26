import { useEffect } from 'react';
import { useSession } from './lib/auth';
import { ROLE_LABELS } from './lib/labels';
import { useRoute } from './lib/router';
import type { Role } from './lib/types';
import { AdminPage } from './pages/AdminPage';
import { CampaignFormPage } from './pages/CampaignFormPage';
import { CampaignPage } from './pages/CampaignPage';
import { CampaignsPage } from './pages/CampaignsPage';
import { DistributionPage } from './pages/DistributionPage';
import { HomePage } from './pages/HomePage';
import { InstrumentPage } from './pages/InstrumentPage';
import { InvestmentPage } from './pages/InvestmentPage';
import { InvestmentsPage } from './pages/InvestmentsPage';
import { IssuerPage } from './pages/IssuerPage';
import { LandingPage } from './pages/LandingPage';
import { PortfolioPage } from './pages/PortfolioPage';
import { RiskProfilePage } from './pages/RiskProfilePage';
import { VerifierPage } from './pages/VerifierPage';

const LINKS: Array<{ href: string; label: string; routes: string[]; role?: Role }> = [
  { href: '#/', label: 'Головна', routes: ['home'], role: 'investor' },
  { href: '#/campaigns', label: 'Кампанії', routes: ['campaigns', 'campaign', 'instrument'] },
  { href: '#/portfolio', label: 'Підбір портфеля', routes: ['portfolio', 'risk-profile'], role: 'investor' },
  { href: '#/investments', label: 'Мої інвестиції', routes: ['investments', 'investment'], role: 'investor' },
  { href: '#/issuer', label: 'Мій бізнес', routes: ['issuer', 'campaign-new', 'distribution'], role: 'issuer' },
  { href: '#/verifier', label: 'Перевірка етапів', routes: ['verifier'], role: 'verifier' },
  { href: '#/admin', label: 'Модерація', routes: ['admin', 'distribution'], role: 'admin' },
];

export function App() {
  const session = useSession();
  const route = useRoute();
  const address = `${route.name}/${Object.values(route.params).join('/')}`;

  useEffect(() => {
    document.documentElement.scrollTop = 0;
  }, [address]);

  if (!session.user) {
    return <LandingPage />;
  }

  return (
    <>
      <header className="topbar">
        <a className="brand" href="#/">
          CrowdInvest
        </a>
        <nav aria-label="Розділи">
          {LINKS.filter((link) => !link.role || session.roles.includes(link.role)).map((link) => (
            <a key={link.href} href={link.href} aria-current={link.routes.includes(route.name) ? 'page' : undefined}>
              {link.label}
            </a>
          ))}
        </nav>
        <span className="who">
          {session.user.profile.preferred_username}
          <br />
          <span className="muted">{session.roles.map((role) => ROLE_LABELS[role]).join(', ') || 'Без ролі'}</span>
        </span>
        <button className="secondary" onClick={() => void session.logout()}>
          Вийти
        </button>
      </header>
      <main key={address}>{page(route.name, route.params, route.query)}</main>
    </>
  );
}

function page(name: string, params: Record<string, string>, query: URLSearchParams) {
  switch (name) {
    case 'home':
      return <HomePage />;
    case 'campaigns':
      return <CampaignsPage />;
    case 'campaign':
      return <CampaignPage campaignId={params.campaignId} suggestedAmount={query.get('amount') ?? ''} />;
    case 'investments':
      return <InvestmentsPage />;
    case 'investment':
      return <InvestmentPage investmentId={params.investmentId} />;
    case 'instrument':
      return <InstrumentPage instrumentId={params.instrumentId} />;
    case 'risk-profile':
      return <RiskProfilePage />;
    case 'portfolio':
      return <PortfolioPage />;
    case 'issuer':
      return <IssuerPage />;
    case 'campaign-new':
      return <CampaignFormPage />;
    case 'distribution':
      return <DistributionPage distributionId={params.distributionId} />;
    case 'verifier':
      return <VerifierPage />;
    case 'admin':
      return <AdminPage />;
    default:
      return <p>Сторінку не знайдено.</p>;
  }
}
