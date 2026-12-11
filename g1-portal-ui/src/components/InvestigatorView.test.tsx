import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { InvestigatorView } from './InvestigatorView';
import type { FraudCase } from '../api';
import { origineSelecteur } from '../sessionAmo';

afterEach(() => {
  window.sessionStorage.clear();
  vi.unstubAllGlobals();
});

it('charge les dossiers avec le jeton et exige une justification avant de décider', async () => {
  window.sessionStorage.setItem('token', 'jeton-de-test');
  let dossier: FraudCase = {
    id: 'dossier-test', fse_id: 'FSE-TEST', statut: 'PENDING_REVIEW', montant: '105.00',
    cree_le: '2026-12-05T09:00:00Z', decide_le: null, decide_par: null, justification: null,
    evaluation: {
      motif: 'Acte à vérifier', dpi_statut: 'ABSENT', controles: { aiTrainingAllowed: true },
      scoring: { risk_score: .78, top_reasons: [
        { feature: 'ratio', libelle: 'Ratio TNR', valeur: 1.6666666666666667, impact: .12, source: 'SHAP' },
      ] },
    },
  };
  const backend = vi.fn(async (path: string, init?: RequestInit) => {
    expect(init?.headers).toMatchObject({ Authorization: 'Bearer jeton-de-test' });
    if (path.endsWith('/decision')) {
      expect(JSON.parse(String(init?.body))).toEqual({ decision: 'APPROVED', justification: 'Acte confirmé.' });
      dossier = { ...dossier, statut: 'APPROVED', decide_par: '42',
        decide_le: '2026-12-05T11:00:00Z', justification: 'Acte confirmé.' };
      return Response.json(dossier);
    }
    return Response.json(path.includes(`statut=${dossier.statut}&`) ? [dossier] : []);
  });
  vi.stubGlobal('fetch', backend);
  render(<InvestigatorView />);

  const approuver = await screen.findByRole('button', { name: 'Approuver et ordonner le paiement' });
  expect(screen.getByText(/observé 1\.67/)).toBeInTheDocument();
  expect(approuver).toBeDisabled();
  fireEvent.change(screen.getByLabelText('Justification obligatoire'), { target: { value: '  ' } });
  expect(approuver).toBeDisabled();
  fireEvent.change(screen.getByLabelText('Justification obligatoire'), { target: { value: 'Acte confirmé.' } });
  fireEvent.click(approuver);
  await waitFor(() => expect(screen.getByText('Agent 42')).toBeInTheDocument());
  expect(screen.getByText('Acte confirmé.')).toBeInTheDocument();
});

/** A fake selector tab (window.opener) answering the portal's token requests in turn. */
function selecteurFactice(reponses: unknown[]) {
  const ouvreur = {
    closed: false,
    postMessage: vi.fn((demande: unknown) => {
      if (demande !== 'amo:session-demandee') return;
      const data = reponses.shift();
      setTimeout(() => {
        const event = new MessageEvent('message', { data, origin: origineSelecteur().origin });
        Object.defineProperty(event, 'source', { value: ouvreur });
        window.dispatchEvent(event);
      }, 0);
    }),
  };
  vi.stubGlobal('opener', ouvreur);
  return ouvreur;
}

it('redemande un jeton au sélecteur après un 401 et rejoue la requête', async () => {
  const ouvreur = selecteurFactice([
    { type: 'amo:session', jeton: 'jeton-expire' }, { type: 'amo:session', jeton: 'jeton-frais' },
  ]);
  const backend = vi.fn(async (path: string, init?: RequestInit) => {
    const auth = (init?.headers as Record<string, string>).Authorization;
    if (auth !== 'Bearer jeton-frais') return new Response(null, { status: 401 });
    return Response.json(path.includes('statut=PENDING_REVIEW&') ? [{
      id: 'd1', fse_id: 'FSE-RENOUVELEE', statut: 'PENDING_REVIEW', montant: '10.00', cree_le: '2026-12-05T09:00:00Z',
      decide_le: null, decide_par: null, justification: null, evaluation: { motif: 'À vérifier' },
    }] : []);
  });
  vi.stubGlobal('fetch', backend);
  render(<InvestigatorView />);

  expect(await screen.findAllByText(/FSE-RENOUVELEE/)).not.toHaveLength(0);
  expect(ouvreur.postMessage).toHaveBeenCalledTimes(2);
  expect(window.sessionStorage.getItem('token')).toBe('jeton-frais');
  expect(screen.queryByText(/Session expirée/)).not.toBeInTheDocument();
});

it('affiche « Session expirée » avec un lien quand le sélecteur n’a plus de session', async () => {
  selecteurFactice([{ type: 'amo:session', jeton: 'jeton-expire' }, { type: 'amo:session-absente' }]);
  vi.stubGlobal('fetch', vi.fn(async () => new Response(null, { status: 401 })));
  render(<InvestigatorView />);

  const lien = await screen.findByRole('link', { name: /Rouvrir l’espace/ });
  expect(lien.getAttribute('href')).toBe(origineSelecteur().href);
});
