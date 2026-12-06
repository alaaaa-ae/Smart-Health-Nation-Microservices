export const medicationColumns = [
  'system', 'code', 'brandName', 'internationalNonproprietaryName', 'strength',
  'pharmaceuticalForm', 'dispensingUnit', 'productClass', 'atcCode', 'ordonnanceRequise',
];

function readRecords(text) {
  if (text.length > 1_000_000) throw new Error('Le fichier CSV dépasse 1 Mo.');
  const source = text.replace(/^\uFEFF/, '');
  const delimiter = source.split(/\r?\n/, 1)[0].includes(';') ? ';' : ',';
  const records = [];
  let row = [];
  let cell = '';
  let state = 'start';

  function finishCell() {
    row.push(cell.trim());
    cell = '';
    state = 'start';
  }

  function finishRow() {
    finishCell();
    if (row.some(Boolean)) records.push(row);
    row = [];
  }

  for (let i = 0; i < source.length; i++) {
    const char = source[i];
    if (state === 'quoted') {
      if (char === '"' && source[i + 1] === '"') {
        cell += '"';
        i++;
      } else if (char === '"') {
        state = 'closed';
      } else {
        cell += char;
      }
    } else if (char === delimiter) {
      finishCell();
    } else if (char === '\r' || char === '\n') {
      if (char === '\r' && source[i + 1] === '\n') i++;
      finishRow();
    } else if (state === 'start' && char === '"') {
      state = 'quoted';
    } else if (state === 'closed' || char === '"') {
      throw new Error('Guillemets CSV invalides.');
    } else {
      state = 'plain';
      cell += char;
    }
  }
  if (state === 'quoted') throw new Error('Une valeur CSV entre guillemets est incomplète.');
  finishRow();
  return records;
}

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
