export function readRecords(text) {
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
