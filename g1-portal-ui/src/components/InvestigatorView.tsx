import { useEffect, useState } from 'react';
import { LogOut, RefreshCw, ShieldCheck } from 'lucide-react';
import {
  getSessionToken, listFraudCases, submitFraudDecision, submitFraudDemo,
  type CaseDecision, type CaseStatus, type FraudCase,
} from '../api';
import { demanderJeton, expiration, oublierSource, origineSelecteur, SessionExpiree, vientDuSelecteur } from '../sessionAmo';

const labels: Record<CaseStatus, string> = {
  PENDING_REVIEW: 'En revue', APPROVED: 'Approuvé', REJECTED: 'Rejeté', AUTO_APPROVED: 'Approuvé automatiquement',
};
const dpiLabels: Record<string, string> = {
  VERIFIE: 'Vérifié', ABSENT: 'Absent — acte fantôme', ACCES_REFUSE: 'Accès refusé', INDISPONIBLE: 'Indisponible',
  ACTE_ABSENT: 'Rencontre trouvée, acte absent',
};
const monnaie = new Intl.NumberFormat('fr-MA', { style: 'currency', currency: 'MAD' });
const horloge = new Intl.DateTimeFormat('fr-MA', {
  timeZone: 'Africa/Casablanca', dateStyle: 'short', timeStyle: 'short',
});
const jourMaroc = new Intl.DateTimeFormat('fr-CA', { timeZone: 'Africa/Casablanca', dateStyle: 'short' });
const mad = (value?: string | number | null) => value == null ? '—' : monnaie.format(Number(value));
const risk = (dossier: FraudCase) => dossier.evaluation.scoring?.risk_score ?? dossier.evaluation.scoring?.fraud_score;
const couleur = (score?: number) => score == null ? 'neutral' : score < 0.4 ? 'success' : score < 0.7 ? 'warning' : 'danger';
const message = (error: unknown) => error instanceof Error ? error.message : 'Une erreur est survenue.';
/** space-selector-ui: it opened this tab and handed over the session. */
const selecteur = origineSelecteur;
/** Renew the token this long before it expires. */
const MARGE_RENOUVELLEMENT_MS = 30_000;

export function InvestigatorView() {
  const [token, setToken] = useState(getSessionToken);
  const [saisie, setSaisie] = useState('');
  const [dossiers, setDossiers] = useState<FraudCase[]>([]);
  const [filtre, setFiltre] = useState<CaseStatus | 'ALL'>('PENDING_REVIEW');
  const [selection, setSelection] = useState('');
  const [brouillon, setBrouillon] = useState<{ id: string; texte: string }>();
  const [chargement, setChargement] = useState(false);
  const [operation, setOperation] = useState(false);
  const [erreur, setErreur] = useState('');
  const [confirmation, setConfirmation] = useState('');
  const [actualisation, setActualisation] = useState(0);
  const [deconnecte, setDeconnecte] = useState(false);
  const [expiree, setExpiree] = useState(false);
  const connecte = Boolean(token);

  function signaler(error: unknown) {
    if (error instanceof SessionExpiree) setExpiree(true);
    else setErreur(message(error));
  }

  // Session handed over by the selector when this tab opens.
  useEffect(() => {
    if (!window.opener) return;
    let actif = true;
    void demanderJeton().then((jeton) => {
      if (actif && jeton) setToken(jeton);
    });
    return () => { actif = false; };
  }, []);

  // Renewal: shortly before the access token expires, ask the selector for a fresh one.
  useEffect(() => {
    if (!token || !vientDuSelecteur()) return;
    const fin = expiration(token);
    if (!fin) return;
    const minuteur = window.setTimeout(() => {
      void demanderJeton().then((jeton) => {
        if (jeton) {
          setToken(jeton);
          setExpiree(false);
        } else {
          setExpiree(true);
        }
      });
    }, Math.max(fin - Date.now() - MARGE_RENOUVELLEMENT_MS, 5_000));
    return () => window.clearTimeout(minuteur);
  }, [token]);

  // Cases: loaded once connected and on "Actualiser" (not on each token renewal).
  useEffect(() => {
    if (!connecte) return;
    const controle = new AbortController();
    setChargement(true);
    setErreur('');
    listFraudCases(controle.signal)
      .then(setDossiers)
      .catch((error) => {
        if (!controle.signal.aborted) {
          setDossiers([]);
          signaler(error);
        }
      })
      .finally(() => { if (!controle.signal.aborted) setChargement(false); });
    return () => controle.abort();
  }, [connecte, actualisation]);

  const liste = dossiers.filter((dossier) => filtre === 'ALL' || dossier.statut === filtre);
  const actif = liste.find((dossier) => dossier.id === selection) ?? liste[0];
  const note = actif && brouillon?.id === actif.id ? brouillon.texte : '';
  const score = actif && risk(actif);
  const enRevue = dossiers.filter((dossier) => dossier.statut === 'PENDING_REVIEW');
  const aujourdhui = jourMaroc.format(new Date());
  const comptes = [
    ['En attente de revue', enRevue.length],
    ['Alertes à haut risque', enRevue.filter((dossier) => (risk(dossier) ?? 0) >= 0.7).length],
    ['Approuvés aujourd’hui', dossiers.filter((dossier) => {
      const date = dossier.decide_le ?? (dossier.statut === 'AUTO_APPROVED' ? dossier.cree_le : null);
      return date && ['APPROVED', 'AUTO_APPROVED'].includes(dossier.statut) && jourMaroc.format(new Date(date)) === aujourdhui;
    }).length],
    ['Rejetés aujourd’hui', dossiers.filter((dossier) =>
      dossier.statut === 'REJECTED' && dossier.decide_le && jourMaroc.format(new Date(dossier.decide_le)) === aujourdhui).length],
    ['Montant en revue', mad(enRevue.reduce((total, dossier) => total + Number(dossier.montant ?? 0), 0))],
  ];

  async function appliquer(action: () => Promise<FraudCase>, demo = false) {
    setOperation(true);
    setErreur('');
    setConfirmation('');
    try {
      const dossier = await action();
      setFiltre(dossier.statut);
      setSelection(dossier.id);
      setBrouillon(undefined);
      setConfirmation(demo ? `FSE de démonstration traitée · ${labels[dossier.statut]}` : 'Décision enregistrée.');
      const suivants = await listFraudCases();
      setDossiers(suivants);
    } catch (error) {
      signaler(error);
    } finally {
      setOperation(false);
    }
  }

  /**
   * Ends the session everywhere: the selector tab that opened this one runs the real logout (it holds
   * the id_token; the identity server then ends the user's sessions on every frontend). Here, the
   * handed-over token is forgotten.
   */
  function seDeconnecter() {
    const ouvreur: Window | null = window.opener;
    if (ouvreur && !ouvreur.closed) ouvreur.postMessage('amo:deconnexion', selecteur().origin);
    sessionStorage.removeItem('token');
    localStorage.removeItem('token');
    oublierSource();
    setToken(null);
    setDossiers([]);
    setBrouillon(undefined);
    setConfirmation('');
    setErreur('');
    setDeconnecte(true);
  }

  function decider(decision: CaseDecision) {
    if (actif && note.trim()) void appliquer(() => submitFraudDecision(actif.id, decision, note.trim()));
  }

  return (
    <section className="investigator" aria-label="Console Inspecteur AMO">
      <header className="card investigator-intro">
        <div className="card-header">
          <div className="card-icon-wrap"><ShieldCheck size={23} /></div>
          <div className="card-header-text"><h3>Inspecteur AMO</h3><p>Contrôle des FSE avant remboursement</p></div>
          <button className="btn btn-outline" disabled={!token || chargement || operation}
            onClick={() => setActualisation((valeur) => valeur + 1)}><RefreshCw size={16} /> Actualiser</button>
          {token && <button className="btn btn-outline" onClick={seDeconnecter}><LogOut size={16} /> Se déconnecter</button>}
        </div>
        {expiree && !deconnecte && <p className="investigator-message" role="alert">
          Session expirée. <a href={selecteur().href}>Rouvrir l’espace depuis le choix de l’espace</a>
        </p>}
        {deconnecte && <p className="investigator-message" role="status">
          Vous êtes déconnecté. <a href={selecteur().href}>Retour au choix de l’espace</a>
        </p>}
        {(import.meta.env.DEV || !token) && (
          <form className="investigator-actions" onSubmit={(event) => {
            event.preventDefault();
            const valeur = saisie.trim();
            if (!valeur) return;
            sessionStorage.setItem('token', valeur);
            oublierSource();
            setSaisie('');
            setToken(valeur);
            setBrouillon(undefined);
            setDossiers([]);
            setActualisation((version) => version + 1);
          }}>
            <label htmlFor="amo-token">Jeton de session AMO</label>
            <input id="amo-token" type="password" autoComplete="off" value={saisie}
              onChange={(event) => setSaisie(event.target.value)} placeholder="Jeton OAuth2 signé" />
            <button className="btn btn-outline" disabled={!saisie.trim() || operation}>Ouvrir la session</button>
          </form>
        )}
      </header>

      {erreur && <p className="investigator-message" role="alert">{erreur}</p>}
      {confirmation && <p className="investigator-message" role="status">{confirmation}</p>}

      {token && <>
        <section className="investigator-kpis" aria-label="Indicateurs AMO">
          {comptes.map(([libelle, valeur]) => <div className="card" key={libelle}>
            <span>{libelle}</span><strong>{valeur}</strong>
          </div>)}
        </section>

        {import.meta.env.DEV && <section className="card investigator-actions" aria-label="Démonstration">
          <strong>FSE de démonstration</strong>
          <button className="btn btn-outline" disabled={operation || chargement}
            onClick={() => void appliquer(() => submitFraudDemo('VALIDE'), true)}>Soumettre FSE valide</button>
          <button className="btn btn-outline" disabled={operation || chargement}
            onClick={() => void appliquer(() => submitFraudDemo('FANTOME'), true)}>Soumettre un acte fantôme</button>
        </section>}

        <div className="investigator-layout">
          <section className="card" aria-label="File des FSE">
            <div className="investigator-actions">
              <h3>Dossiers FSE</h3>
              <label htmlFor="filtre-fse">Statut</label>
              <select id="filtre-fse" value={filtre} disabled={operation} onChange={(event) => {
                setFiltre(event.target.value as CaseStatus | 'ALL');
                setSelection('');
                setBrouillon(undefined);
              }}>
                <option value="PENDING_REVIEW">En revue</option>
                <option value="APPROVED">Approuvés</option>
                <option value="REJECTED">Rejetés</option>
                <option value="AUTO_APPROVED">Approuvés automatiquement</option>
                <option value="ALL">Tous</option>
              </select>
            </div>
            {chargement && <p role="status">Chargement des dossiers…</p>}
            {!chargement && liste.length === 0 && <p>Aucun dossier pour ce statut.</p>}
            <div className="investigator-queue">
              {liste.map((dossier) => {
                const scoreDossier = risk(dossier);
                const evaluation = dossier.evaluation;
                return <button type="button" key={dossier.id} className="investigator-row"
                  disabled={operation} aria-pressed={actif?.id === dossier.id}
                  onClick={() => { setSelection(dossier.id); setBrouillon(undefined); }}>
                  <span className="investigator-row-title"><strong>{dossier.fse_id}</strong>
                    <span className={`badge badge-${couleur(scoreDossier)}`}>
                      {scoreDossier == null ? 'Score indisponible' : `${Math.round(scoreDossier * 100)} %`}
                    </span>
                  </span>
                  <span>INS {evaluation.ins || '—'} · INPE {evaluation.inpe_praticien || '—'}</span>
                  <span>Facturé {mad(evaluation.montant_total_facture)} · Part AMO {mad(dossier.montant)}</span>
                  <span className="investigator-row-title">
                    <span className="badge badge-neutral">{dpiLabels[evaluation.dpi_statut ?? ''] ?? 'DPI indisponible'}</span>
                    <span className="tpill">{labels[dossier.statut]}</span>
                  </span>
                </button>;
              })}
            </div>
          </section>

          {actif && <section className="card" aria-label="Détail de la FSE">
            <header><h3>{actif.fse_id}</h3><p>{actif.evaluation.motif}</p></header>
            <div className="investigator-gauge-wrap">
              <div className="investigator-gauge" role="img" aria-label={
                score == null ? 'Score indisponible' : `Risque ${Math.round(score * 100)} %, seuil de revue 40 %`
              }>
                <span className="investigator-threshold" />
                {score != null && <span className={`investigator-needle badge-${couleur(score)}`}
                  style={{ left: `${score * 100}%` }} />}
              </div>
              <strong>{score == null ? 'Score indisponible' : `${Math.round(score * 100)} %`}</strong>
              <span>Seuil de revue 40 %</span>
            </div>
            <div className="investigator-actions">
              <span className={`badge badge-${actif.evaluation.dpi_statut === 'VERIFIE' ? 'success' : 'neutral'}`}>
                {dpiLabels[actif.evaluation.dpi_statut ?? ''] ?? 'DPI indisponible'}
                {actif.evaluation.encounter_id ? ` — ${actif.evaluation.encounter_id}` : ''}
              </span>
              <span className="badge badge-neutral">Consentement IA · {
                actif.evaluation.controles?.aiTrainingAllowed === true ? 'accordé' :
                  actif.evaluation.controles?.aiTrainingAllowed === false ? 'refusé' : 'indisponible'
              }</span>
            </div>
            <p>TNR {mad(actif.evaluation.base_tnr)} · Part AMO {mad(actif.montant)}</p>
            <section>
              <h4>Contributions au score</h4>
              <ul className="investigator-reasons">
                {(actif.evaluation.scoring?.top_reasons ?? []).map((raison, index) => typeof raison === 'string' ?
                  <li key={raison}>{raison}</li> : <li key={`${raison.feature}-${index}`}>
                    <strong>{raison.libelle}</strong>
                    <span>{raison.source} · observé {
                      typeof raison.valeur === 'number' ? raison.valeur.toFixed(2) : String(raison.valeur ?? '—')
                    }
                      {raison.impact != null ? ` · ${raison.impact > 0 ? '+' : ''}${(raison.impact * 100).toFixed(1)} pts` : ''}
                    </span>
                    {raison.impact != null && <div className="investigator-impact" aria-hidden="true">
                      <span className={raison.impact < 0 ? 'negative' : 'positive'} style={{
                        width: `${Math.min(Math.abs(raison.impact) * 50, 50)}%`,
                        left: raison.impact < 0 ? `${50 - Math.min(Math.abs(raison.impact) * 50, 50)}%` : '50%',
                      }} />
                    </div>}
                  </li>)}
              </ul>
              {!actif.evaluation.scoring?.top_reasons?.length && <p>Aucune contribution disponible.</p>}
            </section>
            {actif.statut === 'PENDING_REVIEW' ? <section className="investigator-decision">
              <h4>Décision humaine</h4>
              <p>Loi 09-08 · La décision appartient à l’agent AMO. La justification est enregistrée dans l’audit.</p>
              {actif.evaluation.demonstration && <p>FSE de démonstration · Aucun virement bancaire.</p>}
              {actif.montant == null && <p>La part AMO doit être liquidée avant l’approbation.</p>}
              <label htmlFor="decision-amo-note">Justification obligatoire</label>
              <textarea id="decision-amo-note" value={note} maxLength={2000} rows={4}
                onChange={(event) => setBrouillon({ id: actif.id, texte: event.target.value })} />
              <div className="investigator-actions">
                <button className="btn btn-primary" disabled={!note.trim() || operation || chargement || actif.montant == null}
                  onClick={() => decider('APPROVED')}>Approuver et ordonner le paiement</button>
                <button className="btn btn-outline" disabled={!note.trim() || operation || chargement}
                  onClick={() => decider('REJECTED')}>Rejeter pour fraude</button>
              </div>
            </section> : <section>
              <h4>Audit de la décision</h4>
              <p>{labels[actif.statut]} {actif.decide_le && `· ${horloge.format(new Date(actif.decide_le))}`}</p>
              {actif.decide_par && <p>Agent {actif.decide_par}</p>}
              {actif.justification && <p>{actif.justification}</p>}
            </section>}
          </section>}
        </div>
      </>}
    </section>
  );
}
