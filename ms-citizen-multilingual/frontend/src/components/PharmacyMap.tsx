import { useEffect, useMemo } from "react";
import L from "leaflet";
import { MapContainer, Marker, Popup, TileLayer, useMap } from "react-leaflet";
import "leaflet/dist/leaflet.css";

export type PharmacyMapItem = {
  id: string;
  name: string;
  city: string;
  area: string;
  distance: string;
  open: boolean;
  medicines: string[];
  latitude: number;
  longitude: number;
};

type PharmacyMapProps = {
  pharmacies: PharmacyMapItem[];
  selectedId?: string;
  onSelect: (id: string) => void;
  openLabel: string;
  closedLabel: string;
};

function MapViewport({ pharmacies }: { pharmacies: PharmacyMapItem[] }) {
  const map = useMap();

  useEffect(() => {
    if (pharmacies.length === 0) return;
    if (pharmacies.length === 1) {
      map.flyTo([pharmacies[0].latitude, pharmacies[0].longitude], 14, { duration: 0.8 });
      return;
    }
    const bounds = L.latLngBounds(pharmacies.map((pharmacy) => [pharmacy.latitude, pharmacy.longitude]));
    map.fitBounds(bounds, { padding: [44, 44], maxZoom: 14, animate: true, duration: 0.8 });
  }, [map, pharmacies]);

  return null;
}

function pharmacyIcon(open: boolean, selected: boolean) {
  return L.divIcon({
    className: "pharmacy-map-icon-wrapper",
    html: `<span class="pharmacy-map-icon ${open ? "is-open" : "is-closed"} ${selected ? "is-selected" : ""}"><span>✚</span></span>`,
    iconSize: selected ? [48, 48] : [38, 38],
    iconAnchor: selected ? [24, 44] : [19, 35],
    popupAnchor: [0, -34],
  });
}

export default function PharmacyMap({ pharmacies, selectedId, onSelect, openLabel, closedLabel }: PharmacyMapProps) {
  const center: [number, number] = [35.5713, -5.3724];
  const mapKey = useMemo(() => pharmacies.map((pharmacy) => pharmacy.id).join("-"), [pharmacies]);

  return (
    <div className="real-map" aria-label="Carte géographique des pharmacies">
      <MapContainer key={mapKey} center={center} zoom={12} scrollWheelZoom zoomControl className="leaflet-map">
        <TileLayer
          attribution='&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
          url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"
        />
        <MapViewport pharmacies={pharmacies} />
        {pharmacies.map((pharmacy) => (
          <Marker
            key={pharmacy.id}
            position={[pharmacy.latitude, pharmacy.longitude]}
            icon={pharmacyIcon(pharmacy.open, pharmacy.id === selectedId)}
            eventHandlers={{ click: () => onSelect(pharmacy.id) }}
          >
            <Popup>
              <div className="pharmacy-popup">
                <strong>{pharmacy.name}</strong>
                <span>{pharmacy.area}, {pharmacy.city}</span>
                <small className={pharmacy.open ? "popup-open" : "popup-closed"}>
                  {pharmacy.open ? openLabel : closedLabel}
                </small>
                <em>{pharmacy.medicines.join(" · ")}</em>
              </div>
            </Popup>
          </Marker>
        ))}
      </MapContainer>
      {pharmacies.length === 0 && <div className="map-empty-overlay">Aucune pharmacie ne correspond aux filtres.</div>}
    </div>
  );
}

