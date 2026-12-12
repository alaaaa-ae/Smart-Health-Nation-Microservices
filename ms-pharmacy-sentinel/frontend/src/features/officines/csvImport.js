import { readRecords } from '../../shared/utils/readCsvRecords';

const officeFields = ['code', 'name', 'address', 'regionCode', 'provinceCode', 'communeCode', 'phone', 'latitude', 'longitude'];
const authorizationFields = ['authorizationNumber', 'authorizationDate', 'authorizationAuthority'];
export const officeColumns = [...officeFields, ...authorizationFields];
const optional = new Set(['communeCode', 'phone', 'latitude', 'longitude']);

function coordinate(value, limit) {
  if (value === null) return null;
  const numeric = Number(value.replace(',', '.'));
  return /^[+-]?(?:\d+(?:[.,]\d+)?|[.,]\d+)$/.test(value) && Number.isFinite(numeric)
    ? numeric : limit + 1;
}

function decisionDate(value) {
  if (!value || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return null;
  const date = new Date(value + 'T00:00:00Z');
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value && !value.startsWith('0000-')
    ? value : null;
}

export function parseOfficeCsv(text) {
  const [header, ...records] = readRecords(text);
  if (!header || records.length === 0) throw new Error('Le CSV doit contenir au moins une officine.');
  if (new Set(header).size !== header.length) throw new Error('L’en-tête contient des colonnes en double.');
  if (records.length > 500) throw new Error('Importez au maximum 500 officines à la fois.');
  const missing = officeColumns.filter(name => !optional.has(name) && !header.includes(name));
  if (missing.length) throw new Error('Colonnes obligatoires manquantes : ' + missing.join(', '));

  return records.map((cells, index) => {
    if (cells.length > header.length) throw new Error(`Enregistrement ${index + 1} : colonnes surnuméraires.`);
    const read = name => cells[header.indexOf(name)] || null;
    const office = Object.fromEntries(officeFields.map(name => [name, read(name)]));
    office.latitude = coordinate(office.latitude, 90);
    office.longitude = coordinate(office.longitude, 180);
    return { office, authorization: {
      number: read('authorizationNumber'),
      date: decisionDate(read('authorizationDate')),
      authority: read('authorizationAuthority'),
    } };
  });
}
