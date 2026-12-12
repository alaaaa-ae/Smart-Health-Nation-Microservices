import React, { useState } from 'react';
import Button from '../../shared/ui/Button';
import KpiStrip from '../../shared/ui/KpiStrip';
import StatusBadge from '../../shared/ui/StatusBadge';
import Icon from '../../shared/ui/Icon';
import FormDrawer from '../../shared/ui/FormDrawer';
import PrescriptionBadge from '../../shared/ui/PrescriptionBadge';
import DataTableCard, { SortHeader, useRegistryTable } from '../../shared/ui/DataTableCard';
import { request } from '../../shared/api/request';
import useData from '../../shared/hooks/useData';
import { authorDetail, dateDetail, dateLabel, downloadCsv, matches, movementAuthor, movementLabels, statusLabels, stockPath, systemLabel, unitLabel } from './stockDisplay';

const emptyFilters = { query: '', productClass: '', status: '' };

export default function StockRegister({ office, token }) {
  const [revision, setRevision] = useState(0);
  const [filters, setFilters] = useState(() => {
    const status = new URLSearchParams(window.location.search).get('disponibilite');
    return { ...emptyFilters, status: Object.hasOwn(statusLabels, status) ? status : '' };
  });
  const [drawer, setDrawer] = useState(null);
  const [notice, setNotice] = useState('');
  const path = stockPath(office);
  const data = useData(path + '?revision=' + revision, token);
  const items = data.data || [];
  const rows = items.filter(item => matches(filters.query, item.name, item.code, item.system, item.ingredient)
    && (!filters.productClass || filters.productClass === item.productClass)
    && (!filters.status || filters.status === item.status));
  const table = useRegistryTable(rows, 'name');
  const classes = [...new Set(items.map(item => item.productClass).filter(Boolean))].sort();

  function filter(key, value) {
    setFilters(current => ({ ...current, [key]: value }));
    table.pagination.setPage(1);
  }

  const toolbar = <div className="registry-toolbar">
    <label className="registry-search"><Icon name="search" /><span className="visually-hidden">Rechercher un médicament</span>
      <input type="search" placeholder="Code ou nom du médicament…" value={filters.query} onChange={event => filter('query', event.target.value)} />
    </label>
    <div className="registry-toolbar-actions">
      <label className="registry-filter"><span className="visually-hidden">Classe</span>
        <select value={filters.productClass} onChange={event => filter('productClass', event.target.value)}>
          <option value="">Classe</option>{classes.map(value => <option key={value}>{value}</option>)}
        </select>
      </label>
      <label className="registry-filter"><span className="visually-hidden">Disponibilité</span>
        <select value={filters.status} onChange={event => filter('status', event.target.value)}>
          <option value="">Disponibilité</option>{Object.entries(statusLabels).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
        </select>
      </label>
      <Button onClick={() => { setFilters(emptyFilters); table.pagination.setPage(1); }}>Réinitialiser</Button>
      <Button disabled={!rows.length} onClick={() => downloadCsv('stock.csv',
        ['Système', 'Code', 'Produit', 'Quantité', 'Seuil d’alerte', 'Unité', 'Disponibilité', 'Mise à jour'],
        table.sorted.map(item => [item.system, item.code, item.name, item.quantity, item.reorderThreshold, item.unit, statusLabels[item.status], item.updatedAt]))}>
        <Icon name="download" />Exporter CSV
      </Button>
      <Button variant="primary" disabled={!data.data} onClick={() => setDrawer({ kind: 'INITIAL' })}>Ajouter un produit</Button>
    </div>
  </div>;

  return <>
    {data.data && <KpiStrip selected={filters.status} onSelect={status => filter("status", status)} items={[
      ["Références suivies", items.length, ""],
      ...["AVAILABLE", "LOW_STOCK", "OUT_OF_STOCK", "UNKNOWN"].map(status => [statusLabels[status], items.filter(item => item.status === status).length, status]),
    ]} />}
    {notice && <p className="stock-save-notice" role="status">{notice}</p>}
    <DataTableCard title="État du stock" note={data.data && `${rows.length} référence(s)`} toolbar={toolbar} loading={data.loading} error={data.error}
      empty={!rows.length && 'Aucun médicament trouvé.'} pagination={table.pagination}>
      <table className="registry-table registry-table-compact stock-table stock-grid">
        <thead><tr><th scope="col">Système / Code</th><SortHeader field="name" label="Nom" table={table} />
          <th scope="col">Présentation</th>
          <SortHeader field="quantity" label="Quantité" table={table} /><th scope="col">Seuil d’alerte</th>
          <th scope="col">Disponibilité</th><SortHeader field="updatedAt" label="Dernière mise à jour" table={table} />
          <th scope="col">Actions</th>
        </tr></thead>
        <tbody>{table.rows.map(item => <tr key={item.medicationId} className={'stock-row-' + item.status.toLowerCase()}>
          <td><span className="registry-reference-system" title={item.system}>{systemLabel(item.system)}</span><br /><code className="stock-code">{item.code}</code></td>
          <td><strong>{item.name}</strong>{item.ingredient && <small>{item.ingredient}</small>}
            {!item.active && <small>Référence désactivée</small>}</td>
          <td>{[item.strength, item.form].filter(Boolean).join(' · ') || '—'}</td>
          <td className="stock-number">{item.quantity ?? '—'}{item.unit && <small>{unitLabel(item.unit, item.quantity)}</small>}</td>
          <td className="stock-number">{item.reorderThreshold ?? '—'}</td>
          <td><StatusBadge tone={"stock-badge-" + item.status.toLowerCase()} label={statusLabels[item.status]} /></td>
          <td title={dateDetail(item.updatedAt)}>{dateLabel(item.updatedAt)}</td>
          <td><div className="stock-inline-actions">
            <StockAction icon="restock" label={item.quantity == null ? 'Initialiser le stock' : 'Réapprovisionner'}
              disabled={!item.active} unavailable="Référence désactivée" onClick={() => setDrawer({ kind: item.quantity == null ? 'INITIAL' : 'RESTOCK', item })} />
            <StockAction icon="edit" label="Corriger l’inventaire" disabled={item.quantity == null} unavailable="Initialisez le stock avant de corriger l’inventaire" onClick={() => setDrawer({ kind: 'CORRECTION', item })} />
            <StockAction icon="warning" label="Définir le seuil d’alerte" disabled={item.quantity == null} unavailable="Initialisez le stock pour définir un seuil" onClick={() => setDrawer({ kind: 'THRESHOLD', item })} />
            <StockAction icon="history" label="Historique des mouvements" onClick={() => setDrawer({ kind: 'HISTORY', item })} />
          </div></td>
        </tr>)}</tbody>
      </table>
    </DataTableCard>
    <a className="registry-card stock-shortage-link" href="/pharmacien/securite-sanitaire/ruptures">
      <strong>Voir les ruptures</strong><span>Retrouvez les stocks faibles et les ruptures détectées.</span><Icon name="next" />
    </a>
    {drawer && <StockDrawer {...drawer} items={items} path={path} token={token} close={() => setDrawer(null)}
      onSaved={message => { setDrawer(null); setNotice(message); setRevision(value => value + 1); }} />}
  </>;
}

function StockAction({ icon, label, disabled, unavailable, onClick }) {
  const tooltip = disabled ? unavailable : label;
  return <span className="stock-action-tooltip"><Button className="registry-icon-action stock-icon-action" aria-label={label} title={tooltip}
    aria-disabled={disabled || undefined} onClick={disabled ? undefined : onClick}><Icon name={icon} /></Button><span className="stock-action-caption" aria-hidden="true">{tooltip}</span></span>;
}

function StockDrawer({ item, kind, items, path, token, close, onSaved }) {
  const [selected, setSelected] = useState(item);
  const [search, setSearch] = useState('');
  const [showTracked, setShowTracked] = useState(false);
  const [quantity, setQuantity] = useState(kind === 'THRESHOLD' ? String(item?.reorderThreshold ?? 0) : '');
  const [reasonType, setReasonType] = useState('');
  const [pending, setPending] = useState(false);
  const [error, setError] = useState('');
  const picking = kind === 'INITIAL' && !item;
  const history = useData(kind === 'HISTORY' ? path + '/' + item.medicationId + '/movements' : null, token);
  const candidates = items.filter(candidate => candidate.active && (showTracked || candidate.quantity == null) && matches(search, candidate.name, candidate.code, candidate.ingredient));
  const hasActiveProducts = items.some(candidate => candidate.active);
  const allTracked = hasActiveProducts && items.every(candidate => !candidate.active || candidate.quantity != null);
  const amount = Number(quantity);
  const preview = quantity && Number.isSafeInteger(amount) && amount >= (kind === "RESTOCK" ? 1 : 0)
    ? amount + (kind === "RESTOCK" ? selected?.quantity ?? 0 : 0) : null;

  async function save(event) {
    event.preventDefault();
    if (!selected || pending) return;
    const fields = new FormData(event.currentTarget);
    if (kind === 'THRESHOLD') {
      if (!Number.isSafeInteger(amount) || amount < 0) {
        setError('Saisissez un seuil entier positif ou nul.');
        return;
      }
      setPending(true);
      setError('');
      try {
        await request(path + '/' + selected.medicationId + '/threshold', {
          token, method: 'PUT', data: { reorderThreshold: amount },
        });
        onSaved(selected.name + ' · seuil d’alerte : ' + amount + ' ' + unitLabel(selected.unit, amount) + '.');
      } catch (failure) {
        setError(failure.message);
        setPending(false);
      }
      return;
    }
    if (kind === "CORRECTION" && amount < selected.quantity
      && !window.confirm("Confirmer la diminution du stock de " + selected.quantity + " à " + amount + " ?")) return;
    const comment = String(fields.get('reason') || '').trim();
    const reason = [kind === 'CORRECTION' ? reasonType : '', fields.get('deliveryNote') && 'Bon : ' + fields.get('deliveryNote'),
      fields.get('receivedOn') && 'Réception : ' + fields.get('receivedOn'), comment].filter(Boolean).join(' · ');
    if ((kind === 'CORRECTION' && (!reasonType || (reasonType === 'Autre' && !comment))) || reason.length > 500) {
      setError('Vérifiez le motif et la longueur du commentaire.');
      return;
    }
    setPending(true);
    setError('');
    try {
      const movement = await request(path + '/' + selected.medicationId + '/movements', {
        token, method: 'POST', data: { kind, quantity: amount, reason },
      });
      onSaved(selected.name + ' · Nouveau solde : ' + movement.newQuantity + ' ' + unitLabel(selected.unit, movement.newQuantity) + '.');
    } catch (failure) {
      setError(failure.message);
      setPending(false);
    }
  }

  const title = picking ? 'Ajouter un produit' : kind === 'HISTORY' ? 'Historique du stock' : kind === 'THRESHOLD' ? 'Seuil d’alerte automatique' : movementLabels[kind];
  return <FormDrawer title={title} description={picking ? 'Sélectionnez une référence active du catalogue des médicaments.' : item?.name}
    context={picking ? 'Catalogue national' : undefined} className={picking ? 'stock-operation-drawer stock-add-drawer' : 'stock-operation-drawer'}
    onClose={close}>
    {kind === 'HISTORY' ? <div className="drawer-body">
      {history.loading && <p role="status">Chargement de l’historique…</p>}
      {history.error && <p className="error" role="alert">{history.error}</p>}
      {history.data?.length === 0 && <p>Aucun mouvement enregistré.</p>}
      {history.data?.length > 0 && <ul className="stock-history">{history.data.map((row, index) => <li key={index}>
        <strong>{movementLabels[row.kind]} · {row.previousQuantity ?? '—'} → {row.newQuantity}</strong>
        <small><time title={dateDetail(row.occurredAt)}>{dateLabel(row.occurredAt)}</time> · <span title={authorDetail(row)}>{movementAuthor(row)}</span></small>{row.reason && <p>{row.reason}</p>}
      </li>)}</ul>}
    </div> : <form className="drawer-form" onSubmit={save}>
      <div className="drawer-body">
        {picking && <fieldset className="drawer-section stock-catalog-section" disabled={pending}>
          <label className="registry-search stock-catalog-search"><Icon name="search" /><span className="visually-hidden">Rechercher dans le catalogue</span>
            <input data-drawer-autofocus type="search" placeholder="Code exact ou nom du médicament…" value={search} onChange={event => setSearch(event.target.value)} />
          </label>
          <label className="stock-tracked-control"><input type="checkbox" checked={showTracked}
            onChange={event => setShowTracked(event.target.checked)} />Afficher les références déjà suivies</label>
          {candidates.length ? <div className="stock-catalog-results">{candidates.map(candidate => {
            const chosen = selected?.medicationId === candidate.medicationId;
            return <button type="button" key={candidate.medicationId} aria-pressed={chosen}
              disabled={candidate.quantity != null} onClick={() => setSelected(candidate)}>
              <span className="registry-badge positive" title={candidate.system}>{systemLabel(candidate.system)}</span>
              <span><strong>{candidate.name} · {candidate.strength}</strong><small>{candidate.ingredient} · {candidate.form}</small><code className="stock-code">{candidate.code}</code></span>
              <PrescriptionBadge required={candidate.prescriptionRequired} />
              {candidate.quantity != null ? <small className="stock-already-added">Déjà en stock</small> :
                <span className="stock-catalog-check" aria-hidden="true">{chosen && '✓'}</span>}
            </button>;
          })}</div> : <div className="stock-catalog-empty">
            <strong>{allTracked && !showTracked && !search ? 'Toutes les références du catalogue sont déjà suivies.' : hasActiveProducts ? 'Aucun résultat pour cette recherche' : 'Le catalogue ne contient aucune référence active'}</strong>
            <p>{allTracked && !showTracked && !search ? 'Utilisez Réapprovisionner depuis le tableau des stocks.' : hasActiveProducts
              ? 'Vérifiez le nom ou le code. Si la fiche est désactivée, demandez à un administrateur de la réactiver.'
              : 'Un administrateur pharmacie doit d’abord créer, importer ou réactiver une fiche médicament.'}</p>
            {hasActiveProducts && search && <Button onClick={() => setSearch('')}>Effacer la recherche</Button>}
          </div>}
          {candidates.length > 0 && candidates.every(candidate => candidate.quantity != null) &&
            <p className="stock-catalog-help"><Icon name="info" />Ces références ont déjà un solde. Utilisez l’action Réapprovisionner dans le tableau des stocks.</p>}
        </fieldset>}
        {kind === 'THRESHOLD' && selected && <fieldset className="drawer-section stock-initial-section" disabled={pending}>
          <h3>Rupture automatique · {selected.name}</h3>
          <label>Seuil minimal *
            <span className="stock-quantity-input"><input name="quantity" type="number" data-drawer-autofocus min="0"
              max={Number.MAX_SAFE_INTEGER} step="1" value={quantity} onChange={event => setQuantity(event.target.value)} required />
              <span>{unitLabel(selected.unit, amount)}</span></span>
          </label>
          <p className="stock-balance-preview"><Icon name="info" />Une rupture est créée automatiquement lorsque le stock atteint zéro. Un stock faible est signalé lorsque la quantité est positive et inférieure ou égale à ce seuil. Un seuil de zéro désactive le signal de stock faible.</p>
        </fieldset>}
        {kind !== 'THRESHOLD' && selected && <fieldset className="drawer-section stock-initial-section" disabled={pending}>
          <h3>{kind === 'RESTOCK' ? 'Réapprovisionnement' : kind === 'CORRECTION' ? 'Correction d’inventaire' : 'Stock initial'}</h3>
          <div className="stock-picked"><span className="registry-badge positive" title={selected.system}>{systemLabel(selected.system)}</span>
            <div><strong>{selected.name} · {selected.strength}</strong>
              <small>{selected.ingredient} · {selected.form} · {selected.code}</small>
              {selected.quantity != null && <small>Solde actuel : {selected.quantity} {unitLabel(selected.unit, selected.quantity)}</small>}
            </div>
          </div>
          <label>{kind === 'RESTOCK' ? 'Quantité à ajouter' : kind === 'INITIAL' ? 'Stock initial' : 'Nouveau solde'} *
            <span className="stock-quantity-input"><input name="quantity" type="number" data-drawer-autofocus={!picking ? true : undefined}
              value={quantity} onChange={event => setQuantity(event.target.value)} min={kind === 'RESTOCK' ? 1 : 0}
              max={Number.MAX_SAFE_INTEGER} step="1" required /><span>{unitLabel(selected.unit, quantity === "" ? null : amount)}</span></span>
          </label>
          {preview !== null && Number.isSafeInteger(preview) && <p className="stock-balance-preview"><Icon name="info" />
            {kind === 'INITIAL' ? 'Solde initial' : 'Nouveau solde'} : <strong>{preview} {unitLabel(selected.unit, preview)}</strong></p>}
          {kind === 'RESTOCK' && <div className="drawer-grid">
            <label>Bon de livraison (facultatif)<input name="deliveryNote" maxLength={80} /></label>
            <label>Date de réception<input name="receivedOn" type="date" /></label>
          </div>}
          {kind === 'CORRECTION' && <>
            {preview !== null && <p className={preview < selected.quantity ? 'stock-negative' : 'stock-positive'}>
              Écart : {preview > selected.quantity ? '+' : ''}{preview - selected.quantity} {unitLabel(selected.unit, Math.abs(preview - selected.quantity))}
            </p>}
            <label>Motif *<select value={reasonType} onChange={event => setReasonType(event.target.value)} required>
              <option value="">Choisir un motif</option>
              {['Inventaire physique', 'Casse', 'Péremption', 'Erreur de saisie', 'Autre'].map(value => <option key={value}>{value}</option>)}
            </select></label>
            <p className="stock-balance-preview"><Icon name="info" />La correction sera enregistrée avec votre compte, la date et le motif.</p>
          </>}
          <label>{kind === 'CORRECTION' && reasonType === 'Autre' ? 'Commentaire *' : 'Commentaire facultatif'}
            <textarea name="reason" required={kind === 'CORRECTION' && reasonType === 'Autre'} maxLength={300} rows={4}
              placeholder={picking ? 'Précision relative à l’initialisation du stock' : undefined} />
          </label>
        </fieldset>}
        {error && <p className="error" role="alert">{error}</p>}
      </div>
      <div className="drawer-footer"><Button onClick={close}>Annuler</Button>
        <Button type="submit" variant="primary" disabled={!selected || pending}>
          {pending ? 'Enregistrement…' : kind === 'INITIAL' ? 'Ajouter au stock' : kind === 'THRESHOLD' ? 'Enregistrer le seuil' : 'Enregistrer'}
        </Button>
      </div>
    </form>}
  </FormDrawer>;
}
