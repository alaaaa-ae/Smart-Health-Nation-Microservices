const provinceNames = {
  RAB: 'Rabat', CAS: 'Casablanca', FES: 'Fès', MAR: 'Marrakech',
  TET: 'Tétouan', TNG: 'Tanger-Assilah',
};

const endpoint = import.meta.env?.VITE_NOMINATIM_SEARCH_URL || 'https://nominatim.openstreetmap.org/search';
const cache = new Map();
let queue = Promise.resolve();
let lastRequest = -Infinity;

function queryOf(...parts) {
  const unique = new Map();
  for (const part of parts) {
    if (part) unique.set(part.toLocaleLowerCase('fr'), part);
  }
  return [...unique.values()].join(', ');
}

export function buildAddressQueries({ address, communeCode, provinceCode, regionCode }) {
  const street = address.trim().replace(/\s+/g, ' ');
  const province = provinceNames[provinceCode] || provinceCode.replaceAll('-', ' ');
  const region = regionCode.replaceAll('-', ' ');
  const commune = /\d/.test(communeCode) ? '' : communeCode.trim().replaceAll('-', ' ');
  const simplifiedStreet = street
    .replace(/\b(?:lot|lotissement|n\s*[°º])\s*[:#]?\s*[\p{L}]*\d+[\p{L}\d/-]*/giu, '')
    .replace(/\b\d{5}\b/g, '')
    .replace(/\s*,\s*,/g, ',')
    .replace(/^[\s,]+|[\s,]+$/g, '');
  return [...new Set([
    queryOf(street, commune, province, region, 'Maroc'),
    queryOf(simplifiedStreet, commune, province, region, 'Maroc'),
    commune || province ? queryOf(commune, province, 'Maroc') : '',
  ].filter(Boolean))];
}

function search(query, signal) {
  const task = queue.then(async () => {
    signal.throwIfAborted();
    const cached = cache.get(query);
    if (cached) return cached;

    const wait = 1000 - (performance.now() - lastRequest);
    if (wait > 0) await new Promise(resolve => setTimeout(resolve, wait));
    signal.throwIfAborted();

    const url = new URL(endpoint);
    url.search = new URLSearchParams({
      format: 'jsonv2', countrycodes: 'ma', limit: '5', 'accept-language': 'fr', addressdetails: '1', q: query,
    }).toString();
    lastRequest = performance.now();
    const response = await fetch(url, { signal: AbortSignal.any([signal, AbortSignal.timeout(10000)]) });
    if (!response.ok) throw new Error('Le service de localisation est indisponible.');

    const results = (await response.json()).map(item => ({
      id: item.place_id,
      label: item.display_name,
      city: item.address?.city || item.address?.town || item.address?.village || item.address?.municipality,
      latitude: item.lat == null || item.lat === '' ? NaN : Number(item.lat),
      longitude: item.lon == null || item.lon === '' ? NaN : Number(item.lon),
      approximate: ['city', 'town', 'village', 'municipality', 'county', 'state', 'administrative', 'postcode']
        .includes(item.addresstype),
    })).filter(item => Number.isFinite(item.latitude) && Math.abs(item.latitude) <= 90
      && Number.isFinite(item.longitude) && Math.abs(item.longitude) <= 180);
    if (cache.size >= 100) cache.delete(cache.keys().next().value);
    cache.set(query, results);
    return results;
  });
  queue = task.catch(() => {});
  return task;
}

export async function geocodeOfficeAddress(fields, signal) {
  const queries = buildAddressQueries(fields);
  for (const [index, query] of queries.entries()) {
    const results = await search(query, signal);
    if (results.length) {
      return { match: results[0], suggestions: index === 0 ? results : [], fallback: index > 0 };
    }
  }
  return { match: null, suggestions: [], fallback: false };
}

