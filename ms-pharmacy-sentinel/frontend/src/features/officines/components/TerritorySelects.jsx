import React, { useState } from 'react';
import useData from '../../../shared/hooks/useData';

export default function TerritorySelects({ token, initialRegion = '', initialProvince = '', filter = false, onFilterChange }) {
  const { data, loading, error } = useData('/pharmacies/territories', token);
  const [region, setRegion] = useState(initialRegion);
  const [province, setProvince] = useState(initialProvince);
  const regions = [...new Set([...(data || []).map(item => item.regionCode), region].filter(Boolean))];
  const provinces = (data || []).filter(item => (!region && filter) || item.regionCode === region)
    .map(item => item.provinceCode);
  const options = [...new Set([...provinces, province].filter(Boolean))];

  function chooseRegion(event) {
    const next = event.target.value;
    const nextProvince = next && !data?.some(item => item.regionCode === next && item.provinceCode === province)
      ? '' : province;
    setRegion(next);
    setProvince(nextProvince);
    onFilterChange?.(event.currentTarget.form, { regionCode: next, provinceCode: nextProvince });
  }

  function chooseProvince(event) {
    const next = event.target.value;
    setProvince(next);
    onFilterChange?.(event.currentTarget.form, { provinceCode: next });
  }

  const regionSelect = (
    <label className={filter ? 'registry-filter' : undefined}>
      <span className={filter ? 'visually-hidden' : undefined}>Région</span>
      <select name="regionCode" required={!filter} value={region} onChange={chooseRegion}>
        <option value="">{loading ? 'Chargement…' : filter ? 'Région' : 'Sélectionner la région'}</option>
        {regions.map(code => <option key={code} value={code}>{code}</option>)}
      </select>
    </label>
  );
  const provinceSelect = (
    <label className={filter ? 'registry-filter' : undefined}>
      <span className={filter ? 'visually-hidden' : undefined}>Province</span>
      <select name="provinceCode" required={!filter} value={province} onChange={chooseProvince}>
        <option value="">{filter ? 'Province' : region ? 'Sélectionner la province' : 'Choisir une région d’abord'}</option>
        {options.map(code => <option key={code} value={code}>{code}</option>)}
      </select>
    </label>
  );

  return <>
    {filter ? <>{provinceSelect}{regionSelect}</> : <>{regionSelect}{provinceSelect}</>}
    {error && <p className="error drawer-wide" role="alert">Référentiel territorial indisponible.</p>}
  </>;
}
