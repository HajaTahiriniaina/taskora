# notification-service : remesure de la mémoire avec memswap_limit (R6, Manuel, 16/12/2026)

Référence : [recette T0](2026-12-14-notification-t0-recette.md) R6 ; [rapport d'infrastructure T0](2026-12-14-notification-t0-infra.md) §1 et §2 ; N-ADR-7.

Commit mesuré : `edeff1b` (`origin/main`), qui porte `mem_limit: 512m` et `memswap_limit: 512m` sur `notification`. Pile jetable `taskora-notif-memswap` (profil `notification`, surcouche `docker-compose.notification-dev.yml`), secrets aléatoires éphémères, `--env-file /dev/null` (aucun `.env` lu), ports sur `127.0.0.1` hors ports de la pile `taskora`, verrou Docker partagé tenu. Pile détruite par `down -v` ; aucun conteneur, volume ni réseau du projet ne reste.

## Résultats

| Contrôle | Résultat |
|---|---|
| Limites appliquées (`docker inspect`) | `Memory` = `MemorySwap` = 536 870 912 (512 Mio, aucun swap) |
| État de santé | `healthy` |
| Mémoire 20 s après `healthy` | 254 Mio (mesure T0 : 215 Mio) |
| Charge | 8 000 requêtes `GET /api/notifications` sur l'écoute publiée, 8 en parallèle : 8 000 réponses 404 |
| Mémoire en fin de charge | 292 Mio (échantillons `docker stats` toutes les 2 s ; maximum échantillonné 292 Mio) |
| Pic cgroup (`memory.peak`) | 330 018 816 octets, soit 314,7 Mio (mesure T0 : 320 Mio) |
| Swap utilisé (`memory.swap.peak`) | 0 |
| `OOMKilled` / redémarrages | `false` / 0 |
| Critère N-ADR-7 : pic + 30 % <= 512 Mio | 314,7 x 1,3 = 409 Mio : **tenu** |

Conclusion : avec `memswap_limit` égal à `mem_limit`, le pic reste à 315 Mio, sans swap ni arrêt par manque de mémoire. `mem_limit: 512m` est confirmé. La mesure de T0 (320 Mio, swap permis) et la nouvelle sont équivalentes.

## Réserves

- La mesure de T0 ne décrit pas les requêtes de ses 8 000 appels. En T0, notification-service n'expose aucun endpoint métier : la charge utilisée ici (`GET /api/notifications`, réponse 404, sans jeton) n'éprouve que la pile HTTP et la chaîne de filtres, comme on peut le supposer pour T0. Si la mesure de T0 visait d'autres routes, la comparaison reste indicative.
- La charge ne couvre ni la file ni le relais d'envoi push (T3) : la remesure avec ceux-ci reste à faire quand ils existeront (N-ADR-7).
- Mesure sur macOS (arm64, Docker Desktop) : le cgroup est celui de la machine virtuelle Linux ; un hôte x86 pourrait différer de quelques Mio.

## Décisions proposées à Paul

Aucune. R6, première partie (remesure avec `memswap_limit`) : levée. La seconde partie (comparaison en temps constant du secret interne) reste à BackReviewer, en T3.
