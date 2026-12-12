import { readRecords } from '../../shared/utils/readCsvRecords';

export const medicationColumns = [
  'system', 'code', 'brandName', 'internationalNonproprietaryName', 'strength',
  'pharmaceuticalForm', 'dispensingUnit', 'productClass', 'atcCode', 'ordonnanceRequise',
];

export function parseMedicationCsv(text) {
  const [header, ...records] = readRecords(text);
  if (!header || !records.length) throw new Error('Le fichier doit contenir un en-tête et au moins un médicament.');
  if (new Set(header).size !== header.length) throw new Error('L’en-tête contient des colonnes en double.');
  if (records.length > 500) throw new Error('Importez au maximum 500 médicaments à la fois.');

  return records.map((cells, index) => {
    if (cells.length > header.length) throw new Error(`Enregistrement ${index + 1} : colonnes surnuméraires.`);
    const data = Object.fromEntries(medicationColumns.map(name => [name, cells[header.indexOf(name)] || null]));
    const status = data.ordonnanceRequise?.toLowerCase();
    data.ordonnanceRequise = ['true', 'oui', '1'].includes(status) ? true
      : ['false', 'non', '0'].includes(status) ? false : null;
    return data;
  });
}
