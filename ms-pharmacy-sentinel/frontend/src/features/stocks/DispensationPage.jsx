import React, { useEffect, useState } from 'react';
import Icon from '../../shared/ui/Icon';
import './dispensation.css';
import Button from '../../shared/ui/Button';
import { request } from '../../shared/api/request';
import useData from '../../shared/hooks/useData';
import { stockPath } from './stockDisplay';

function createDispensationId() {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('');
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-');
}

export default function DispensationPage({ office, token }) {
  const stock = useData(stockPath(office), token);
  const [patient, setPatient] = useState(null);
  const [prescriptions, setPrescriptions] = useState([]);
  const [selected, setSelected] = useState('');
  const [medicationId, setMedicationId] = useState('');
  const [submission, setSubmission] = useState(null);
  const [status, setStatus] = useState(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const options = { token, headers: { 'X-Pharmacy-Code': office.code } };
  const prescription = prescriptions.find(item => item.prescriptionRef === selected);
  const line = prescription?.lines[0];
  const available = stock.data?.filter(item => item.active && item.quantity > 0) || [];

  const product = available.find(item => item.medicationId === medicationId);
  const prescribedMax = line?.prescribedQuantity == null ? Infinity : Math.floor(line.prescribedQuantity);
  const maxQuantity = Math.min(prescribedMax, product?.quantity ?? Infinity);
  const published = status?.publication === 'PUBLIEE';
  const pendingId = status?.publication === 'EN_ATTENTE' ? status.dispensationId : null;
  const step = status ? 3 : line ? 2 : patient ? 1 : 0;

  useEffect(() => {
    if (!pendingId) return undefined;
    const controller = new AbortController();
    let timer;
    let attempts = 0;

    async function poll() {
      try {
        const next = await request('/dispensation/' + pendingId, {
          token, headers: { 'X-Pharmacy-Code': office.code }, signal: controller.signal,
        });
        if (controller.signal.aborted) return;
        setStatus(current => current?.dispensationId === pendingId && current.publication !== 'PUBLIEE'
          ? next : current);
        if (next.publication === 'EN_ATTENTE' && ++attempts < 10) timer = setTimeout(poll, 3000);
      } catch {
        // The manual refresh remains available if the automatic check fails.
      }
    }

    timer = setTimeout(poll, 1500);
    return () => {
      clearTimeout(timer);
      controller.abort();
    };
  }, [pendingId, office.code, token]);

  async function run(action) {
    setBusy(true);
    setError('');
    try {
      await action();
    } catch (failure) {
      setError(failure.message);
    } finally {
      setBusy(false);
    }
  }

  function identify(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const cnie = new FormData(form).get('cnie').trim();
    setPatient(null);
    setPrescriptions([]);
    setSelected('');
    setMedicationId('');
    setSubmission(null);
    setStatus(null);
    run(async () => {
      const result = await request('/dispensation/identification', { ...options, method: 'POST', data: { cnie } });
      const items = await request('/dispensation/' + result.contextId + '/prescriptions', options);
      form.reset();
      setPatient(result);
      setPrescriptions(items);
      if (items.length === 1) setSelected(items[0].prescriptionRef);
    });
  }

  function confirm(event) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const data = submission || {
      dispensationId: createDispensationId(), contextId: patient.contextId, prescriptionRef: selected,
      lines: [{ lineRef: line.lineRef, medicationId: form.get('medicationId'),
        quantity: Number(form.get('quantity')), daysSupply: Number(form.get('daysSupply')) }],
    };
    setSubmission(data);
    run(async () => {
      try {
        setStatus(await request('/dispensation/confirm', { ...options, method: 'POST', data }));
      } catch (failure) {
        if ([400, 409, 422].includes(failure.status)) setSubmission(null);
        throw failure;
      }
    });
  }

  return <div className="dispensation">
    <ol className="pharmacist-workflow" aria-label="Étapes de la dispensation">
      {['Identifier le patient', 'Choisir la prescription', 'Confirmer la remise'].map((label, index) =>
        <li key={label} aria-current={index === step ? 'step' : undefined} data-complete={index < step}>
          <span aria-hidden="true">{index < step ? '✓' : index + 1}</span>{label}
          {index < step && <span className="visually-hidden"> terminée</span>}
        </li>)}
    </ol>
    <div className="dispensation-grid" aria-busy={busy}>
      <div className="dispensation-stack">
        <section className="registry-card dispensation-panel" aria-labelledby="dispensation-patient">
          <header className="dispensation-heading">
            <span className="dispensation-icon"><Icon name="search" /></span>
            <div><h2 id="dispensation-patient">Identifier le patient</h2>
              <p>Recherchez ses prescriptions actives avec sa CIN.</p></div>
          </header>
          <form className="dispensation-search" onSubmit={identify}>
            <label htmlFor="dispensation-cnie">CIN du patient</label>
            <input id="dispensation-cnie" name="cnie" required maxLength={16} autoComplete="off"
              autoCapitalize="characters" spellCheck={false} placeholder="Saisir la CIN" />
            <Button type="submit" variant="primary" disabled={busy || Boolean(submission && !status)}>
              <Icon name="search" /> Chercher les prescriptions
            </Button>
          </form>
          {!patient && error && <p className="dispensation-error" role="alert">{error}</p>}
          {patient && <div className={'dispensation-coverage' + (patient.droitsOuverts ? ' is-open' : '')} role="status">
            <strong>{patient.droitsOuverts ? 'Droits AMO ouverts' : 'Droits AMO fermés'}</strong>
            <span>{patient.droitsOuverts ? (patient.organismeAmo || 'À l’identification') : 'La remise reste possible hors AMO.'}</span>
          </div>}
        </section>

        <section className="registry-card dispensation-panel" aria-labelledby="dispensation-prescriptions">
          <header className="dispensation-heading">
            <span className="dispensation-icon"><Icon name="menu" /></span>
            <div><h2 id="dispensation-prescriptions">Prescriptions actives</h2>
              <p>{patient ? `${prescriptions.length} prescription${prescriptions.length === 1 ? '' : 's'}` : 'Identifiez le patient pour afficher ses prescriptions.'}</p></div>
          </header>
          {patient && !prescriptions.length && <p className="dispensation-empty">Aucune prescription active trouvée.</p>}
          {prescriptions.length > 0 && <fieldset className="dispensation-options" disabled={busy || Boolean(submission)}>
            <legend className="visually-hidden">Choisir la prescription</legend>
            {prescriptions.map(item => <label className="dispensation-option" key={item.prescriptionRef}>
              <input type="radio" name="prescription" checked={selected === item.prescriptionRef} onChange={() => {
                setSelected(item.prescriptionRef);
                setMedicationId('');
              }} />
              <span><strong>{item.lines[0].name}</strong><small>{item.prescriptionRef}</small></span>
              <Icon name="next" />
            </label>)}
          </fieldset>}
        </section>
      </div>

      <section className="registry-card dispensation-panel dispensation-detail" aria-labelledby="dispensation-remise">
        <header className="dispensation-heading">
          <span className="dispensation-icon"><Icon name="pill" /></span>
          <div><h2 id="dispensation-remise">Remise du médicament</h2>
            <p>Vérifiez la prescription et renseignez le produit remis.</p></div>
        </header>
        {patient && error && <p className="dispensation-error" role="alert">{error}</p>}
        {!line && <div className="dispensation-empty dispensation-empty-detail">
          <span className="dispensation-icon"><Icon name="pill" /></span>
          <strong>Aucune prescription sélectionnée</strong>
          <span>Choisissez une prescription pour préparer la remise.</span>
        </div>}
        {line && <div className="dispensation-prescribed">
          <div><span>Médicament prescrit</span><strong>{line.name}</strong></div>
          <dl>
            {line.dosage && <div><dt>Posologie</dt><dd>{line.dosage}</dd></div>}
            {line.prescribedQuantity != null && <div><dt>Quantité prescrite</dt><dd>{line.prescribedQuantity} {line.unit}</dd></div>}
          </dl>
        </div>}
        {line && !status && <form key={selected} className="dispensation-form" onSubmit={confirm}>
          {stock.loading && <p role="status">Chargement du stock…</p>}
          {stock.error && <p className="dispensation-error" role="alert">{stock.error}</p>}
          {!stock.loading && !stock.error && !available.length && <p className="dispensation-empty">
            Aucun produit actif en stock dans cette officine. <a href="/pharmacien/stocks">Consulter le stock</a>
          </p>}
          <fieldset disabled={busy || Boolean(submission)}>
            <legend className="visually-hidden">Informations de la remise</legend>
            <label>Produit réellement remis
              <select name="medicationId" required value={medicationId} onChange={event => setMedicationId(event.target.value)}>
                <option value="">Sélectionner dans le stock</option>
                {available.map(item => <option key={item.medicationId} value={item.medicationId}>
                  {item.name} · {item.code}
                </option>)}
              </select>
            </label>
            {product && <p className="dispensation-stock">En stock dans {office.code} <strong>{product.quantity} {product.unit}</strong></p>}
            <div className="dispensation-quantities">
              <label>Quantité remise<input name="quantity" type="number" required min="1" step="1"
                max={Number.isFinite(maxQuantity) ? maxQuantity : undefined} /></label>
              <label>Jours de traitement<input name="daysSupply" type="number" required min="1" step="1" /></label>
            </div>
          </fieldset>
          {submission && <p className="dispensation-empty">Utilisez la même confirmation pour vérifier le résultat de l’envoi.</p>}
          <div className="dispensation-actions">
            <Button type="submit" variant="primary" disabled={busy || (!submission && (!product || maxQuantity < 1))}>
              {submission ? 'Reprendre la confirmation' : 'Confirmer la remise'} <Icon name="arrow" />
            </Button>
          </div>
        </form>}
        {status && <div className="dispensation-result" role="status">
          <div><strong>Remise enregistrée</strong>
            <p>{published ? 'Délivrance transmise pour traitement.' : 'Transmission de la délivrance en attente.'}</p>
          </div>
          {!published && <Button type="button" disabled={busy}
            onClick={() => run(async () => setStatus(await request('/dispensation/' + status.dispensationId, options)))}>
            <Icon name="restore" /> Actualiser le statut
          </Button>}
        </div>}
      </section>
    </div>
  </div>;
}
