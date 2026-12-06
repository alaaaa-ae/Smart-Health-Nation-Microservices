import React, { useEffect } from 'react';
import { icon } from 'leaflet';
import { MapContainer, Marker, TileLayer, useMapEvents } from 'react-leaflet';
import markerImage from 'leaflet/dist/images/marker-icon.png';
import markerImageRetina from 'leaflet/dist/images/marker-icon-2x.png';
import markerShadow from 'leaflet/dist/images/marker-shadow.png';
import 'leaflet/dist/leaflet.css';

const morocco = [31.8, -7.1];
const overviewZoom = 5;
const locationZoom = 15;
const markerIcon = icon({
  iconUrl: markerImage,
  iconRetinaUrl: markerImageRetina,
  shadowUrl: markerShadow,
  iconSize: [25, 41],
  iconAnchor: [12, 41],
  shadowSize: [41, 41],
});

function OfficeMarker({ position, recenter, resetVersion, disabled, onPick }) {
  const latitude = position?.latitude;
  const longitude = position?.longitude;

  function pick(latlng) {
    if (disabled) return;
    const { lat, lng } = latlng.wrap();
    onPick(lat, lng);
  }

  const map = useMapEvents({ click: event => pick(event.latlng) });

  useEffect(() => {
    if (latitude === undefined || longitude === undefined) {
      map.setView(morocco, overviewZoom, { animate: false });
    } else if (recenter) {
      map.setView([latitude, longitude], locationZoom, { animate: false });
    }
  }, [latitude, longitude, map, recenter, resetVersion]);

  return position && <Marker position={[latitude, longitude]} icon={markerIcon} draggable={!disabled}
    alt="Position de l’officine" title="Position de l’officine"
    eventHandlers={{ dragend: event => pick(event.target.getLatLng()) }} />;
}

export default function OfficeCoordinatesMap(props) {
  const { position } = props;
  return <MapContainer className="office-coordinate-map" scrollWheelZoom={false}
    center={position ? [position.latitude, position.longitude] : morocco}
    zoom={position ? locationZoom : overviewZoom}>
    <TileLayer url="https://tile.openstreetmap.org/{z}/{x}/{y}.png" maxZoom={19}
      attribution={'&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'} />
    <OfficeMarker {...props} />
  </MapContainer>;
}

