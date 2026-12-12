// Calls whose error responses carry a business body (row errors, rejected batch) that the
// shared request() helper does not return. Same base path and headers as request().
const root = '/api/v1/sentinel';

export async function callApi(path, { token, method = 'GET', data } = {}) {
  const headers = { Accept: 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (data) headers['Content-Type'] = 'application/json';
  const response = await fetch(root + path, { method, headers, body: data ? JSON.stringify(data) : undefined });
  const body = await response.json().catch(() => null);
  return { status: response.status, ok: response.ok, body };
}

export function errorMessage({ status, body }) {
  if (body?.detail) return body.detail;
  if (status === 401) return 'La session a expiré. Reconnectez-vous.';
  if (status === 403) return 'Votre compte n’a pas accès à cette opération.';
  if (status === 502 || status === 503) return 'Le service Pharmacy Sentinel est indisponible.';
  return 'Impossible de terminer cette opération. Réessayez dans un instant.';
}

export const regionLabels = {
  'TANGER-TETOUAN-AL-HOCEIMA': 'Tanger-Tétouan-Al Hoceïma', ORIENTAL: 'L’Oriental', 'FES-MEKNES': 'Fès-Meknès',
  'RABAT-SALE-KENITRA': 'Rabat-Salé-Kénitra', 'BENI-MELLAL-KHENIFRA': 'Béni Mellal-Khénifra',
  'CASABLANCA-SETTAT': 'Casablanca-Settat', 'MARRAKECH-SAFI': 'Marrakech-Safi', 'DRAA-TAFILALET': 'Drâa-Tafilalet',
  'SOUSS-MASSA': 'Souss-Massa', 'GUELMIM-OUED-NOUN': 'Guelmim-Oued Noun',
  'LAAYOUNE-SAKIA-EL-HAMRA': 'Laâyoune-Sakia El Hamra', 'DAKHLA-OUED-ED-DAHAB': 'Dakhla-Oued Ed-Dahab',
};
