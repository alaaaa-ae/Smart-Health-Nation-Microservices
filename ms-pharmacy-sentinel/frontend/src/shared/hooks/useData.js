import { useEffect, useState } from 'react';
import { request } from '../api/request';

export default function useData(path, token) {
  const [result, setResult] = useState(null);
  useEffect(() => {
    if (!path) return;
    const controller = new AbortController();
    request(path, { token, signal: controller.signal })
      .then((data) => {
        if (!controller.signal.aborted) setResult({ path, token, state: { data } });
      })
      .catch((error) => {
        if (!controller.signal.aborted) setResult({ path, token, state: { error: error.message } });
      });
    return () => controller.abort();
  }, [path, token]);
  return result && result.path === path && result.token === token ? result.state : { loading: Boolean(path) };
}
