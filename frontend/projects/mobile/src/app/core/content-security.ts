/**
 * Hôtes que l'application peut joindre. La page livrée ne connaît pas encore l'adresse du serveur : cette
 * seconde politique, plus stricte, s'ajoute à la sienne avant le démarrage.
 */
export function connectPolicy(server: null | string): string {
  return ["connect-src 'self'", ...(server ? [new URL(server).origin] : [])].join(' ');
}

export function restrictNetwork(server: null | string): void {
  const meta = document.createElement('meta');
  meta.httpEquiv = 'Content-Security-Policy';
  meta.content = connectPolicy(server);
  document.head.append(meta);
}
