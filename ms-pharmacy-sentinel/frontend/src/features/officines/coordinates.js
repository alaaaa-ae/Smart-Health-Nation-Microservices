const decimal = /^[+-]?(?:\d+(?:[.,]\d*)?|[.,]\d+)$/;

function coordinate(value, limit, label) {
  const text = String(value ?? '').trim();
  if (!text) return { error: `${label} est requise.` };
  if (!decimal.test(text)) return { error: 'Saisissez un nombre décimal.' };

  const number = Number(text.replace(',', '.'));
  if (!Number.isFinite(number) || Math.abs(number) > limit) {
    return { error: `Saisissez une valeur entre -${limit} et ${limit}.` };
  }
  return { value: number };
}

export function validateOfficeCoordinates({ latitude, longitude }) {
  const lat = coordinate(latitude, 90, 'La latitude');
  const lng = coordinate(longitude, 180, 'La longitude');
  const errors = { latitude: lat.error, longitude: lng.error };
  if (lat.error || lng.error) return { errors, position: null, outsideMorocco: false };

  const position = { latitude: lat.value, longitude: lng.value };
  const outsideMorocco = lat.value < 20.5 || lat.value > 36 || lng.value < -17.5 || lng.value > -0.9;
  return { errors, position, outsideMorocco };
}

