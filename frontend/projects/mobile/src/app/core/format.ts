/** « aujourd’hui à 14:05 », « hier à 09:30 », « le 3 déc. à 18:00 ». */
export function formatSyncTime(at: number): string {
  const date = new Date(at);
  const time = date.toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' });
  const midnight = new Date();
  midnight.setHours(0, 0, 0, 0);
  const yesterday = new Date(midnight);
  yesterday.setDate(midnight.getDate() - 1);
  if (date >= midnight) {
    return `aujourd’hui à ${time}`;
  }
  const day = date.toLocaleDateString('fr-FR', { day: 'numeric', month: 'short' });
  return `${date >= yesterday ? 'hier' : `le ${day}`} à ${time}`;
}

/** Même présentation que le web : o, Ko, Mo. */
export function formatSize(bytes: number): string {
  if (bytes < 1024) {
    return `${bytes} o`;
  }
  if (bytes < 1024 * 1024) {
    return `${Math.round(bytes / 1024)} Ko`;
  }
  return `${(bytes / 1024 / 1024).toFixed(1).replace('.', ',')} Mo`;
}

/** Numéro d'une adresse (`/tableaux/12`), ou `null`. */
export function routeId(value: null | string): null | number {
  return value && /^[1-9]\d{0,14}$/.test(value) ? Number(value) : null;
}
