// Liens à jeton dans le fragment (docs/specs/mise-en-production.md, « Lot 1 »). Le front ne vérifie
// jamais la signature ni l'expiration : le serveur tranche.

/** Jeton brut d'un fragment `clé=jeton` ; `null` si le fragment est absent, autre ou vide. */
export function fragmentToken(fragment: null | string, key: 'invite' | 'token'): null | string {
  return fragment?.startsWith(`${key}=`) ? fragment.slice(key.length + 1) || null : null;
}

/** Adresse portée par un jeton d'inscription lisible ; `null` pour toute autre entrée. */
export function readInviteEmail(token: string): null | string {
  try {
    const parts = token.split('.');
    if (parts.length !== 2) return null;
    const binary = atob(parts[0].replace(/-/g, '+').replace(/_/g, '/'));
    const bytes = Uint8Array.from(binary, (c) => c.charCodeAt(0));
    const payload: unknown = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(bytes));
    const { e, p, v } = (payload ?? {}) as { e?: unknown; p?: unknown; v?: unknown };
    return v === 1 && p === 'signup' && typeof e === 'string' && e ? e : null;
  } catch {
    return null;
  }
}
