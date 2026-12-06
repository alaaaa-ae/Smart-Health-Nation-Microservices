import { useCallback, useEffect, useRef, useState } from 'react';
import { geocodeOfficeAddress } from '../geocoding';

function readFields(form) {
  const fields = new FormData(form);
  return Object.fromEntries(['address', 'communeCode', 'provinceCode', 'regionCode']
    .map(name => [name, String(fields.get(name) || '').trim()]));
}

export default function useOfficeGeocoding(onLocate) {
  const [state, setState] = useState({});
  const queued = useRef(null);
  const running = useRef(null);
  const lastAttempt = useRef(null);

  const cancel = useCallback(() => {
    clearTimeout(queued.current);
    queued.current = null;
    running.current?.abort();
    running.current = null;
  }, []);
  useEffect(() => cancel, [cancel]);

  function invalidate() {
    cancel();
    lastAttempt.current = null;
    setState({});
  }

  function choose(match, result = state) {
    onLocate(match.latitude, match.longitude);
    setState({ ...result, match, loading: false });
  }

  async function locate(form, automatic = false) {
    const fields = readFields(form);
    if (!fields.address || !fields.regionCode || !fields.provinceCode) {
      if (!automatic) setState({ message: 'Renseignez l’adresse, la région et la province pour lancer la recherche.' });
      return;
    }
    const key = JSON.stringify(fields);
    if (running.current?.key === key || (automatic && lastAttempt.current === key)) return;
    cancel();
    lastAttempt.current = key;
    const controller = new AbortController();
    controller.key = key;
    running.current = controller;
    setState({ loading: true });
    try {
      const result = await geocodeOfficeAddress(fields, controller.signal);
      if (controller.signal.aborted) return;
      if (result.match) choose(result.match, result);
      else setState({ message: 'Adresse introuvable. Vérifiez la saisie ou placez le marqueur sur la carte.' });
    } catch {
      if (!controller.signal.aborted) setState({ message: 'Recherche indisponible. Vous pouvez placer le marqueur sur la carte.' });
    } finally {
      if (running.current === controller) running.current = null;
    }
  }

  function schedule(form) {
    clearTimeout(queued.current);
    queued.current = setTimeout(() => {
      queued.current = null;
      if (form.isConnected && readFields(form).address.length > 8) locate(form, true);
    }, 850);
  }

  return { ...state, locate, schedule, invalidate, cancel, choose };
}

