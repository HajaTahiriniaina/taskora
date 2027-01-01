// Proxy de `npm run mobile:serve` : l'application appelle sa propre origine, le CORS n'entre pas en jeu.
// Cible : la pile locale, http://localhost:8080. TASKORA_PROXY en désigne une autre, toujours sur cette
// machine. Aucun fichier .env n'est lu.
const target = new URL(process.env.TASKORA_PROXY ?? 'http://localhost:8080');
if (target.protocol !== 'http:' || !['127.0.0.1', 'localhost'].includes(target.hostname)) {
  throw new Error('TASKORA_PROXY : seulement http://localhost:PORT ou http://127.0.0.1:PORT.');
}

const route = { changeOrigin: true, target: target.origin };

// Un fichier peut être redirigé vers le stockage : suivi ici, le navigateur ne parle qu'à sa propre origine.
export default { '/api': route, '/uploads': { ...route, followRedirects: true } };
