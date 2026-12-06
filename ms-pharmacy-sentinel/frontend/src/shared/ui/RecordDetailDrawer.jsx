import React, { useState } from 'react';
import Button from './Button';
import DataFeedback from './DataFeedback';
import FormDrawer from './FormDrawer';
import Icon from './Icon';
import StatusBadge from './StatusBadge';
import RegistryHistory from './RegistryHistory';
import { request } from '../api/request';
import '../styles/record-detail.css';

export function DetailSection({ title, fields, children }) {
  return <section className="record-section">
    <h3>{title}</h3>
    {fields && <dl className="record-fields">
      {fields.map(([label, value, wide]) => <div key={label} className={wide ? 'record-wide' : undefined}>
        <dt>{label}</dt><dd>{value ?? '—'}</dd>
      </div>)}
    </dl>}
    {children}
  </section>;
}

export default function RecordDetailDrawer({
  title, state, record, setRecord, icon, name, reference, statusLabel, closeHref, editHref,
  resourcePath, deactivateDescription, reactivateDescription, token, children,
}) {
  const [confirm, setConfirm] = useState(false);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState('');
  const detail = record || state.data;

  const activating = detail?.active === false;
  const action = activating ? "Réactiver" : "Désactiver";
  async function changeStatus() {
    setPending(true);
    setError('');
    try {
      setRecord(await request(resourcePath + (activating ? '/reactivation' : '/deactivation'), { token, method: 'PUT' }));
      setConfirm(false);
    } catch (failure) {
      setError(failure.message);
    } finally {
      setPending(false);
    }
  }

  return <FormDrawer title={title} closeHref={closeHref}>
    <div className="drawer-form">
      <div className="drawer-body record-body">
        <DataFeedback state={state} />
        {detail && <>
          <div className="record-summary">
            <span className="record-icon"><Icon name={icon} /></span>
            <div className="record-identity"><h3>{name}</h3><code>{reference}</code></div>
            <StatusBadge enabled={detail.active} positive={statusLabel[0]} negative={statusLabel[1]} />
          </div>
          {children}
          <RegistryHistory key={String(detail.active)} path={resourcePath + "/history"} token={token} />
        </>}
      </div>
      {confirm && <section className="record-confirm" aria-label="Confirmation du changement de statut">
            <strong>Confirmer : {action.toLowerCase()} ?</strong>
            <p>{activating ? reactivateDescription : deactivateDescription}</p>
            {error && <p className="error" role="alert">{error}</p>}
            <div className="record-confirm-actions">
              <Button disabled={pending} onClick={() => { setConfirm(false); setError(''); }}>Annuler</Button>
              <Button variant={activating ? "primary" : "secondary"} className={activating ? "" : "record-danger"} disabled={pending} onClick={changeStatus}>{pending ? 'En cours…' : 'Confirmer'}</Button>
            </div>
      </section>}
      <footer className="drawer-footer record-footer">
        {detail && !confirm && <Button className={activating ? "" : "record-danger"} onClick={() => setConfirm(true)}><Icon name={activating ? "restore" : "power"} />{action}</Button>}
        <div>
          <Button href={closeHref}>Fermer</Button>
          {detail && <Button href={editHref} variant="primary"><Icon name="edit" /> Modifier</Button>}
        </div>
      </footer>
    </div>
  </FormDrawer>;
}
