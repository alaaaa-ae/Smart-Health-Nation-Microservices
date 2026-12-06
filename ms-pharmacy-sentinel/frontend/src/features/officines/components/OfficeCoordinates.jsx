import React, { lazy, Suspense, useEffect, useId, useRef, useState } from 'react';
import Button from '../../../shared/ui/Button';
import Icon from '../../../shared/ui/Icon';
import { validateOfficeCoordinates } from '../coordinates';
import './office-coordinates.css';

const OfficeCoordinatesMap = lazy(() => import('./OfficeCoordinatesMap'));

export default function OfficeCoordinates({ values, addressVersion, approximate, onChange, showErrors, disabled }) {
  const guidanceId = useId();
  const [mapEditVersion, setMapEditVersion] = useState(addressVersion);
  const [recenter, setRecenter] = useState(true);
  const [resetVersion, setResetVersion] = useState(0);
  const [locating, setLocating] = useState(false);
  const [locationError, setLocationError] = useState('');
  const requestId = useRef(0);
  const { position, outsideMorocco } = validateOfficeCoordinates(values);

  useEffect(() => {
    requestId.current += 1;
    setLocating(false);
    setLocationError('');
  }, [addressVersion]);

  function cancelLocation() {
    requestId.current += 1;
    setLocating(false);
    setLocationError('');
  }

  function place(latitude, longitude, center) {
    setMapEditVersion(addressVersion);
    setRecenter(center);
    onChange({ latitude: latitude.toFixed(6), longitude: longitude.toFixed(6) });
  }

  function reset() {
    cancelLocation();
    setMapEditVersion(addressVersion);
    setRecenter(true);
    setResetVersion(version => version + 1);
    onChange({ latitude: '', longitude: '' });
  }

  function locate() {
    setLocationError('');
    if (!navigator.geolocation) {
      setLocationError('La géolocalisation est indisponible dans ce navigateur.');
      return;
    }
    const id = ++requestId.current;
    setLocating(true);
    navigator.geolocation.getCurrentPosition(({ coords }) => {
      if (id !== requestId.current) return;
      setLocating(false);
      setResetVersion(version => version + 1);
      place(coords.latitude, coords.longitude, true);
    }, (failure) => {
      if (id !== requestId.current) return;
      setLocating(false);
      setLocationError(failure.code === 1
        ? 'Accès à la localisation refusé. Choisissez un point sur la carte.'
        : failure.code === 3 ? 'La recherche de votre position a expiré.' : 'Votre position est indisponible.');
    }, { timeout: 10000, maximumAge: 0 });
  }

  const promptLocation = !position && showErrors;

  return <fieldset className="drawer-section" disabled={disabled} aria-labelledby="office-coordinates">
    <h3 id="office-coordinates">Localisation sur la carte</h3>
    <div className="drawer-grid">
      <div className="drawer-wide">
        <div className="office-map-frame" role="region" tabIndex={-1} aria-label="Carte de localisation de l’officine"
          aria-describedby={promptLocation ? guidanceId : undefined}>
          <Suspense fallback={<p className="office-map-loading" role="status">Chargement de la carte…</p>}>
            <OfficeCoordinatesMap position={position} recenter={recenter || mapEditVersion !== addressVersion}
              resetVersion={resetVersion + addressVersion} disabled={disabled}
              onPick={(latitude, longitude) => {
                cancelLocation();
                place(latitude, longitude, false);
              }} />
          </Suspense>
        </div>
        {promptLocation && <p className="coordinate-error" id={guidanceId} role="alert">Localisez l’officine à partir de son adresse ou placez un marqueur sur la carte.</p>}
        <p className="office-map-hint">Cliquez sur la carte ou déplacez le marqueur pour ajuster la position.</p>
        {approximate && <p className="coordinate-warning" role="status">Position approximative : vérifiez et ajustez le marqueur sur la carte.</p>}
        {outsideMorocco && <p className="coordinate-warning" role="status">Ces coordonnées semblent situées hors du Maroc.</p>}
        <div className="office-map-actions">
          <Button onClick={locate} disabled={disabled || locating}><Icon name="pin" />{locating ? 'Localisation…' : 'Utiliser ma position'}</Button>
          <Button onClick={reset} disabled={disabled}><Icon name="restore" />Réinitialiser la position</Button>
        </div>
        {locationError && <p className="coordinate-error" role="alert">{locationError}</p>}
      </div>
    </div>
  </fieldset>;
}
