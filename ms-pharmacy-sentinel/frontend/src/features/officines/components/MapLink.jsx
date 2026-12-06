import React from 'react';
import Icon from '../../../shared/ui/Icon';

export default function MapLink({ office }) {
  const { latitude, longitude } = office;
  if (latitude == null || longitude == null) return 'Coordonnées indisponibles';
  const url = `https://www.openstreetmap.org/?mlat=${latitude}&mlon=${longitude}#map=16/${latitude}/${longitude}`;
  return <a className="row-link" href={url} target="_blank" rel="noreferrer"><Icon name="pin" /> Voir sur la carte</a>;
}
