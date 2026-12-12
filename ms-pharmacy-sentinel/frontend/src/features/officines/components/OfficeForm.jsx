import React, { useRef, useState } from 'react';
import { request } from '../../../shared/api/request';
import Button from '../../../shared/ui/Button';
import Icon from '../../../shared/ui/Icon';
import OfficeCoordinates from './OfficeCoordinates';
import useOfficeGeocoding from './useOfficeGeocoding';
import TerritorySelects from './TerritorySelects';
import { validateOfficeCoordinates } from '../coordinates';
import { endpoint, officeLink, officeApi } from '../paths';

export default function OfficeForm({ token, office, cancel }) {
  const [pending, setPending] = useState(false);
  const [error, setError] = useState('');
  const [coordinates, setCoordinates] = useState(() => ({
    latitude: office?.latitude?.toString() ?? '',
    longitude: office?.longitude?.toString() ?? '',
  }));
  const [showCoordinateErrors, setShowCoordinateErrors] = useState(false);
  const [addressVersion, setAddressVersion] = useState(0);
  const lastBlurredAddress = useRef(office?.address?.trim() ?? '');
  const geocode = useOfficeGeocoding((latitude, longitude) => {
    setCoordinates({ latitude: latitude.toFixed(6), longitude: longitude.toFixed(6) });
    setAddressVersion(version => version + 1);
    setShowCoordinateErrors(false);
  });

  function onAddressBlur(event) {
    const address = event.currentTarget.value.trim();
    if (address === lastBlurredAddress.current) return;
    lastBlurredAddress.current = address;
    if (address.length > 8) geocode.schedule(event.currentTarget.form);
  }

  function onTerritoryChange(event) {
    if (!['regionCode', 'provinceCode'].includes(event.target.name)) return;
    const form = event.target.form;
    const shouldLocate = geocode.loading || geocode.match
      || form.elements.address.value.trim() !== (office?.address?.trim() ?? '') || !office;
    geocode.invalidate();
    if (shouldLocate) geocode.schedule(form);
  }

  async function submit(event) {
    event.preventDefault();
    if (geocode.loading) return;
    const { position } = validateOfficeCoordinates(coordinates);
    if (!position) {
      setShowCoordinateErrors(true);
      event.currentTarget.querySelector('.office-map-frame')?.focus();
      return;
    }
    const fields = Object.fromEntries(new FormData(event.currentTarget));
    const {
      pharmacistNom, pharmacistPrenom, pharmacistCin, pharmacistEmail, pharmacistTelephone,
      ...officeFields
    } = fields;
    geocode.cancel();
    const data = {
      ...officeFields,
      code: office?.code || fields.code,
      communeCode: fields.communeCode.trim() || null,
      phone: fields.phone.trim() || null,
      ...position,
    };
    const pharmacist = office ? null : {
      nom: pharmacistNom.trim(),
      prenom: pharmacistPrenom.trim(),
      cin: pharmacistCin.trim().toUpperCase(),
      email: pharmacistEmail.trim(),
      telephone: pharmacistTelephone.trim() || null,
    };
    setPending(true);
    setError('');
    try {
      const saved = await request(office ? officeApi(office.code) : endpoint + '/public',
        { token, method: office ? 'PUT' : 'POST', data: office ? data : {
          pharmacy: { ...data, sector: 'PUBLIC' }, pharmacist,
        } });
      window.location.assign(officeLink(saved.code));
    } catch (failure) {
      setError(failure.message);
      setPending(false);
    }
  }

  return <form className="drawer-form" onSubmit={submit}>
    <div className="drawer-body">
      <fieldset className="drawer-section" disabled={pending} aria-labelledby="office-identification">
        <h3 id="office-identification">Informations générales</h3>
        <div className="drawer-grid">
          <label>Code officine <span className="drawer-required">*</span><input name="code" defaultValue={office?.code} required readOnly={!!office} maxLength={64} pattern="[A-Za-z0-9_\-]+" placeholder="Ex. RAB-001" /></label>
          <label>Nom de l’officine <span className="drawer-required">*</span><input name="name" defaultValue={office?.name} required maxLength={160} /></label>
          <label>Téléphone <small>(facultatif)</small><input name="phone" defaultValue={office?.phone} type="tel" maxLength={32} /></label>
        </div>
      </fieldset>
      {!office && <fieldset className="drawer-section" disabled={pending}>
        <h3>Pharmacien responsable</h3>
        <div className="drawer-grid">
          <label>Nom <span className="drawer-required">*</span><input name="pharmacistNom" required maxLength={80} autoComplete="family-name" /></label>
          <label>Prénom <span className="drawer-required">*</span><input name="pharmacistPrenom" required maxLength={80} autoComplete="given-name" /></label>
          <label>CIN <span className="drawer-required">*</span><input name="pharmacistCin" required maxLength={10} pattern="[A-Za-z]{1,2}[0-9]{3,8}" placeholder="AB123456" autoComplete="off" /></label>
          <label>E-mail <span className="drawer-required">*</span><input name="pharmacistEmail" type="email" required maxLength={254} autoComplete="email" /></label>
          <label>Téléphone (facultatif)<input name="pharmacistTelephone" type="tel" pattern="\+?[0-9]{8,15}" placeholder="+212612345678" autoComplete="tel" /></label>
        </div>
      </fieldset>}
      <fieldset className="drawer-section" disabled={pending} aria-labelledby="office-address">
        <h3 id="office-address"><label htmlFor="office-street">Adresse de l’officine <span className="drawer-required">*</span></label></h3>
        <div className="office-address-panel">
          <div className="office-address-input">
            <Icon name="pin" />
            <input id="office-street" name="address" defaultValue={office?.address} required maxLength={255}
              placeholder="Numéro, rue et quartier" onBlur={onAddressBlur} onChange={geocode.invalidate} />
          </div>
          <div className="office-address-actions">
            <Button onClick={event => geocode.locate(event.currentTarget.form)} disabled={pending || geocode.loading}>
              <Icon name="search" />
              {geocode.loading ? 'Recherche de l’adresse…' : 'Localiser l’adresse sur la carte'}
            </Button>
            <small>Recherche d’adresses par <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">OpenStreetMap</a></small>
          </div>
          {geocode.message && <p className="coordinate-warning" role="status">{geocode.message}</p>}
          {geocode.suggestions?.length > 1 && <ul className="office-address-results" aria-label="Adresses proposées">
            {geocode.suggestions.map(item => <li key={item.id}>
              <Button aria-pressed={item.id === geocode.match?.id} onClick={() => geocode.choose(item)}>
                <span>{item.label}{item.city && !item.label.includes(item.city) && ` · ${item.city}`}</span>
              </Button>
            </li>)}
          </ul>}
        </div>
      </fieldset>
      <fieldset className="drawer-section" disabled={pending} aria-labelledby="office-administration" onChange={onTerritoryChange}>
        <h3 id="office-administration">Zone administrative</h3>
        <div className="drawer-grid">
          <TerritorySelects token={token} initialRegion={office?.regionCode} initialProvince={office?.provinceCode} />
          <label>Code commune <small>(facultatif)</small><input name="communeCode" defaultValue={office?.communeCode} maxLength={32}
            onChange={geocode.invalidate} onBlur={event => {
              const form = event.currentTarget.form;
              if (!office || form.elements.address.value.trim() !== (office.address?.trim() ?? '')) geocode.schedule(form);
            }} /></label>
        </div>
      </fieldset>
      <OfficeCoordinates values={coordinates} addressVersion={addressVersion}
        approximate={Boolean(geocode.match && (geocode.fallback || geocode.match.approximate))}
        onChange={point => { geocode.invalidate(); setCoordinates(point); }}
        showErrors={showCoordinateErrors} disabled={pending} />
    </div>
    <div className="drawer-footer">
      {error && <p className="error" role="alert">{error}</p>}
      <Button href={cancel}>Annuler</Button>
      <Button type="submit" variant="primary" disabled={pending || geocode.loading}>{pending ? 'Enregistrement…' : office ? 'Enregistrer les modifications' : 'Ajouter la pharmacie'}</Button>
    </div>
  </form>;
}
