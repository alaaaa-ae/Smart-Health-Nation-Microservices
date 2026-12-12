// Daily sales file: one line per medication, aggregated (no patient data).
//   system;code;quantite
//   http://www.whocc.no/atc;N02BE01;42
const aliases = { system: ['system', 'systeme', 'système'], code: ['code'], quantity: ['quantite', 'quantité', 'quantity'] };

export function parseSalesCsv(text) {
  if (text.length > 1_000_000) throw new Error('Le fichier CSV dépasse 1 Mo.');
  const lines = text.replace(/^﻿/, '').split(/\r?\n/).map(line => line.trim()).filter(Boolean);
  if (lines.length < 2) throw new Error('Le fichier doit contenir un en-tête et au moins une ligne de vente.');
  const delimiter = lines[0].includes(';') ? ';' : ',';
  const header = lines[0].split(delimiter).map(cell => cell.trim().toLowerCase());
  const index = Object.fromEntries(Object.entries(aliases)
    .map(([field, names]) => [field, header.findIndex(name => names.includes(name))]));
  const missing = Object.entries(index).filter(([, position]) => position < 0).map(([field]) => field);
  if (missing.length) throw new Error('Colonnes attendues : system;code;quantite.');
  if (lines.length - 1 > 500) throw new Error('Importez au maximum 500 lignes à la fois.');

  return lines.slice(1).map(line => {
    const cells = line.split(delimiter).map(cell => cell.trim().replace(/^"(.*)"$/, '$1'));
    const raw = cells[index.quantity] || '';
    return {
      system: cells[index.system] || '',
      code: cells[index.code] || '',
      quantity: /^\d+$/.test(raw) ? Number(raw) : null,
      rawQuantity: raw,
    };
  });
}
