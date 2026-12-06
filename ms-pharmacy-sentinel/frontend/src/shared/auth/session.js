const devTokenKey = 'pharmacy-dev-token';

export function getAccessToken() {
  const localToken = import.meta.env.DEV ? getDevToken() : null;
  return localToken || localStorage.getItem('token');
}

export function getDevToken() {
  return sessionStorage.getItem(devTokenKey);
}

export function setDevToken(token) {
  sessionStorage.setItem(devTokenKey, token);
}

export function clearDevToken() {
  sessionStorage.removeItem(devTokenKey);
}
