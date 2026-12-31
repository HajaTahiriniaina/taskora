// Jetons d'inscription de test, au format de docs/specs/mise-en-production.md « Lot 1 » :
// base64url(charge) + "." + base64url(HMAC-SHA256(clé, "taskora:" + usage + ":" + base64url(charge))).
// La clé est factice : le front ne vérifie jamais la signature. Partagé avec les specs unitaires,
// donc uniquement des API du navigateur (Web Crypto).

const FAKE_KEY = 'cle-factice-de-test-sans-aucune-valeur-0123456789';

export interface InvitePayload {
  e?: unknown;
  p?: unknown;
  v?: unknown;
  x?: unknown;
}

export function base64url(bytes: Uint8Array): string {
  return btoa(Array.from(bytes, (b) => String.fromCharCode(b)).join(''))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
}

/** Signe un segment de charge quelconque (déjà encodé, éventuellement illisible). */
export async function signSegment(segment: string, usage = 'signup'): Promise<string> {
  const encoder = new TextEncoder();
  const key = await crypto.subtle.importKey(
    'raw',
    encoder.encode(FAKE_KEY),
    { hash: 'SHA-256', name: 'HMAC' },
    false,
    ['sign'],
  );
  const mac = await crypto.subtle.sign('HMAC', key, encoder.encode(`taskora:${usage}:${segment}`));
  return `${segment}.${base64url(new Uint8Array(mac))}`;
}

/** Jeton `signup` lisible pour l'adresse donnée ; `overrides` remplace des champs de la charge. */
export function inviteToken(email: string, overrides: InvitePayload = {}): Promise<string> {
  const payload = {
    e: email,
    p: 'signup',
    v: 1,
    x: Math.floor(Date.now() / 1000) + 7 * 24 * 3600,
    ...overrides,
  };
  return signSegment(base64url(new TextEncoder().encode(JSON.stringify(payload))));
}
