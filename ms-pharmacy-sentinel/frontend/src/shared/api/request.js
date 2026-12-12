const root = '/api/v1/sentinel';

export async function request(path, { token, method = 'GET', data, signal, headers: extraHeaders } = {}) {
  const headers = { Accept: 'application/json', ...extraHeaders };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (data) headers['Content-Type'] = 'application/json';

  const response = await fetch(root + path, {
    method, headers, body: data ? JSON.stringify(data) : undefined, signal,
  });

  if (!response.ok) {
    const messages = {
      400: 'Vérifiez les champs du formulaire.',
      401: 'La session a expiré. Reconnectez-vous.',
      403: 'Le rôle Administrateur pharmacie est requis.',
      404: 'Cette officine est introuvable.',
      409: 'Ce code officine est déjà utilisé.',
      422: 'La province sélectionnée ne correspond pas à la région du référentiel.',
      502: 'Le service Pharmacy Sentinel est indisponible.',
      503: 'Le service Pharmacy Sentinel est indisponible.',
    };
    const problem = (response.headers.get('content-type') || '').includes('application/problem+json')
      ? await response.json().catch(() => null) : null;
    const error = new Error(problem?.detail || messages[response.status] || 'Impossible de terminer cette opération. Réessayez dans un instant.');
    error.status = response.status;
    throw error;
  }
  return response.json();
}
