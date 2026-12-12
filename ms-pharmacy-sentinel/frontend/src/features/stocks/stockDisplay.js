export const statusLabels = { UNKNOWN: 'Stock inconnu', AVAILABLE: 'Disponible', LOW_STOCK: 'Stock faible', OUT_OF_STOCK: 'Stock à zéro' };
export const movementLabels = { INITIAL: 'Stock initial', RESTOCK: 'Réapprovisionnement', CORRECTION: 'Correction', DISPENSATION: 'Dispensation' };
export const stockPath = office => '/pharmacist/offices/' + encodeURIComponent(office.code) + '/stocks';
const calendar = new Intl.DateTimeFormat('fr-FR', {day: '2-digit', month: '2-digit', year: 'numeric'});
const time = new Intl.DateTimeFormat('fr-FR', {hour: '2-digit', minute: '2-digit'});
export const dateLabel = value => value ? calendar.format(new Date(value)) + ' à ' + time.format(new Date(value)) : '—';
export const dateDetail = value => value ? new Date(value).toLocaleString('fr-FR', {dateStyle: 'full', timeStyle: 'long'}) : undefined;
export { systemLabel } from '../../shared/utils/referenceLabel.js';
export const unitLabel = (unit, quantity) => /^bo[iî]tes?$/i.test(unit?.trim()) ? (quantity == null ? 'Boîte' : quantity === 1 ? 'boîte' : 'boîtes') : unit;
export const movementAuthor = row => row.kind === 'DISPENSATION' ? 'Système (dispensation)' : row.actorName || 'Pharmacien';
export const authorDetail = row => row.actorUid && row.kind !== 'DISPENSATION' ? 'Identifiant · …' + String(row.actorUid).slice(-4) : undefined;
export function matches(query, ...values) {
  const term = query.trim().toLocaleLowerCase('fr');
  return !term || values.some(value => String(value ?? '').toLocaleLowerCase('fr').includes(term));
}

export function downloadCsv(filename, header, rows) {
  const csv = [header, ...rows].map(row => row.map(value => {
    const input = String(value ?? '');
    const cell = typeof value === 'string' && /^[\s\uFEFF]*[=+@-]|^[\t\r\n]/u.test(input) ? "'" + input : input;
    return '"' + cell.replaceAll('"', '""') + '"';
  }).join(';')).join('\r\n');
  const url = URL.createObjectURL(new Blob(['\uFEFF', csv], { type: 'text/csv;charset=utf-8' }));
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
