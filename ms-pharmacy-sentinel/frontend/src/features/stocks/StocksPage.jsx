import React, { useState } from 'react';
import AppHeader from '../../shared/layout/AppHeader';
import SidebarNav from '../../shared/layout/SidebarNav';
import PageBanner from '../../shared/layout/PageBanner';
import Button from '../../shared/ui/Button';
import Icon from '../../shared/ui/Icon';
import useData from '../../shared/hooks/useData';
import { getAccessToken, setDevToken } from '../../shared/auth/session';
import LoginButton from '../../shared/auth/LoginButton';
import StockRegister from './StockRegister';
import StockJournal from './StockJournal';
import DispensationPage from './DispensationPage';
import PharmacistDashboard from './PharmacistDashboard';
import PharmacistShortagesPage from '../safety/pages/PharmacistShortagesPage';
import PharmacovigilancePage from '../safety/pages/PharmacovigilancePage';
import SalesImportPage from '../collecte/pages/SalesImportPage';
import { pharmacistSales } from '../collecte/paths';
import { pharmacistPharmacovigilance, pharmacistShortages } from '../safety/paths';
import '../safety/safety.css';
import '../../shared/styles/admin.css';
import './stocks.css';
import './pharmacist-workspace.css';

const home = '/pharmacien';
const legacyShortages = home + '/ruptures';
const pages = {
  [home]: { label: 'Tableau de bord', title: 'Tableau de bord de la pharmacie', icon: 'grid', Page: PharmacistDashboard },
  [home + '/dispensation']: { label: 'Dispensation', title: 'Délivrer une prescription', icon: 'pill', Page: DispensationPage,
    subtitle: 'Identifiez le patient, retrouvez sa prescription et confirmez la remise.' },
  [home + '/stocks']: { label: 'Stocks', title: 'Gestion du stock', icon: 'box', Page: StockRegister,
    subtitle: 'Consultez les quantités et gérez les réapprovisionnements et les seuils d’alerte.' },
  [home + '/mouvements']: { label: 'Journal du stock', title: 'Historique des mouvements', icon: 'history', Page: StockJournal,
    subtitle: 'Retrouvez les entrées, les sorties et les corrections de stock.' },
  [pharmacistShortages]: { label: 'Mes ruptures', title: 'Mes ruptures', icon: 'warning', Page: PharmacistShortagesPage,
    subtitle: 'Suivez les ruptures et les stocks faibles de votre pharmacie.' },
  [pharmacistPharmacovigilance]: { label: 'Pharmacovigilance', title: 'Pharmacovigilance', icon: 'shield', Page: PharmacovigilancePage,
    subtitle: 'Enregistrez un effet indésirable et consultez vos déclarations.' },
  [pharmacistSales]: { label: 'Import des ventes', title: 'Import des ventes', icon: 'upload', Page: SalesImportPage,
    subtitle: 'Importez les ventes quotidiennes et vérifiez leurs envois.' },
};

const groups = [
  ['Pilotage', [home]], ['Dispensation', [home + '/dispensation']],
  ['Stock', [home + '/stocks', home + '/mouvements']],
  ['Sécurité sanitaire', [pharmacistShortages, pharmacistPharmacovigilance]],
  ['Collecte', [pharmacistSales]],
].map(([label, paths]) => [label, paths.map(href => ({ href, label: pages[href].label, icon: pages[href].icon }))]);

export default function StocksPage({ path }) {
  const pagePath = path === legacyShortages ? pharmacistShortages : path;
  const [token, setToken] = useState(getAccessToken);
  const [dark, setDark] = useState(() => localStorage.getItem('pharmacy-admin-theme') === 'dark');
  const [expanded, setExpanded] = useState(false);
  const offices = useData(token ? '/me/pharmacies' : null, token);
  const office = offices.data?.[0];
  const { label, title, subtitle, Page } = pages[pagePath];

  function toggleTheme() {
    localStorage.setItem('pharmacy-admin-theme', dark ? 'light' : 'dark');
    setDark(!dark);
  }

  return <div className="admin-shell admin-shell-compact pharmacist-shell" data-theme={dark ? 'dark' : 'light'}>
    <a className="pharmacist-skip-link" href="#pharmacist-main">Aller au contenu</a>
    <AppHeader dark={dark} toggleTheme={toggleTheme} expanded={expanded} home={home} profileFallback="Pharmacien" profileDetail={office?.name}
      toggleNavigation={() => setExpanded(!expanded)} />
    <div className="admin-shell-body">
      <SidebarNav expanded={expanded} subtitle="Espace pharmacien" activePath={pagePath} groups={groups} />
      <div className="admin-workspace">
        <PageBanner title={title} subtitle={subtitle} section={label} home={home}
          detail={office && <p className="pharmacist-office-detail"><Icon name="shop" />{[office.name, office.code, office.city].filter(Boolean).join(" · ")}</p>} />
        <main id="pharmacist-main" tabIndex={-1} className="admin-content pharmacist-workspace">
          {import.meta.env.DEV && (!token || offices.error) && <form className="registry-card stock-session"
            onSubmit={event => {
              event.preventDefault();
              const value = new FormData(event.currentTarget).get('accessToken').trim();
              if (value) { setDevToken(value); setToken(value); }
            }}>
            <label>Jeton PHARMACIEN de développement<input name="accessToken" type="password" required /></label>
            <Button type="submit" variant="primary">Ouvrir l’espace</Button>
          </form>}
          {!token && <div className="registry-card stock-session"><p>Connectez-vous avec un compte pharmacien.</p>
            <LoginButton returnTo={path} /></div>}
          {offices.loading && <p role="status">Chargement des officines…</p>}
          {offices.error && <div className="registry-card stock-session error" role="alert">
            <p>{offices.error}</p>
            {offices.error.includes('session a expiré') && <LoginButton returnTo={path}>Se reconnecter</LoginButton>}
          </div>}
          {offices.data?.length === 0 && <div className="registry-card pharmacist-empty"><h2>Aucune officine ne vous est affectée.</h2><p>Contactez l’administration.</p></div>}
          {office && <Page key={office.code} office={office} token={token} />}
        </main>
      </div>
    </div>
  </div>;
}

export function isPharmacistPage(path) {
  return Object.hasOwn(pages, path) || path === legacyShortages;
}
