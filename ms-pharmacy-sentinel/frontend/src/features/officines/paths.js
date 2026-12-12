export const directory = '/admin/officines';
export const privateOfficeImport = '/admin/officines-privees/importer';
export const publicDirectory = '/officines';
export const endpoint = '/pharmacies';
export const officeLink = (code) => `${directory}/fiche/${encodeURIComponent(code)}`;
export const officeApi = (code) => `${endpoint}/${encodeURIComponent(code)}`;
