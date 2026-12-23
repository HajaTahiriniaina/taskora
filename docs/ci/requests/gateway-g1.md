# Demande CI et infrastructure — gateway, tranche G1 (BackAli → Manuel, 23/12/2026)

Ordre de travail : [phase-7-gateway-workorder-g1.md](../../specs/phase-7-gateway-workorder-g1.md) ; ADR G-ADR-10 à 16 ; base : [gateway-g0.md](gateway-g0.md). Avis de Manuel attendu sur les valeurs mémoire et sur la durée des passes compat. **Aucun effet sur l'exploitation à la fusion** : clé à `legacy`, profil non activé.

## GG1-1. Jobs inchangés
`gateway-build`, `gateway-quality`, `gateway-sonar` et `gateway-security` gardent leurs commandes et leurs seuils ; les tests unitaires et d'intégration de G1 y tournent déjà :
`cd services && ./mvnw -B -ntp -pl security-jwt,gateway -am verify`.

## GG1-2. Infrastructure (lot INF, après fusion des PR #81 et #82)
| Fichier | Changement |
|---|---|
| `frontend/nginx.conf` | une `map` par cible et `$route_…` dans les 15 emplacements relayés de `/api/` (G-ADR-10 point 2) ; `/uploads/` et écoute 8088 inchangées |
| `frontend/docker/taskora-upstream` | clés `API_GATEWAY_UPSTREAM` (`legacy` \| `gateway:8080`, défaut `legacy`, variable `upstream_api_gateway`) et `GATEWAY_LOGIN_LIMIT` (`off` \| `on`, défaut `off`, variable `gateway_login_limit`), ajoutées **à la fin** de `KEYS` et de `KEYS_ADDED_LATER` ; refus de `gateway:8080` si la santé n'est pas `UP` en 3 s, avant toute écriture |
| `docker-compose.yml`, `web` | les deux clés, valeurs initiales d'un volume neuf ; pas de `depends_on` vers `gateway` |
| `docker-compose.yml`, `gateway` | `GATEWAY_LOGIN_LIMIT_ENABLED: "true"` (autorisation seulement), `GATEWAY_LOGIN_LIMIT_MAX_FAILURES_PER_IP: "0"`, `stop_grace_period: 35s`, `mem_limit` et `memswap_limit` mesurés |
| `services/gateway/Dockerfile` | `MaxRAMPercentage=40`, `-XX:MaxDirectMemorySize=128m`, à ajuster par la mesure |
| `.env.example` | noms et commentaires, aucune valeur secrète |

## GG1-3. Scripts
- **Nouveau** `frontend/docker/tests/nginx-routing-gateway.sh`, sur le modèle de `nginx-routing-import.sh` : SC-GW-014, 015 et 020. Le faux `gateway` répond `UP` sur `/actuator/health` et peut être arrêté. Inclure un POST `chunked` invalide à travers nginx : noter le statut et vérifier que l'amont ne reçoit rien.
- **Nouveau** `.github/scripts/gateway-compose-check.sh` : utilisateur, lecture seule, `cap_drop`, réseau `backend` seul, aucun port publié, volumes en lecture seule, limites mémoire égales, aucun secret reçu, `web` sans dépendance vers `gateway`, clés à `legacy` et `off` par défaut.
- **À adapter après accord de Paul** (ordre de travail §6) : `taskora-upstream-migration.sh` cas (a).

## GG1-4. `gateway-image`
- Monter un fichier d'amonts de test (`GATEWAY_UPSTREAMS_FILE`) ; `UP` en moins de 10 s, inchangé.
- Cas inverse : sans fichier, la santé répond 503 pendant 10 s, le conteneur reste en marche ; le fichier ajouté, elle passe `UP` sans redémarrage (SC-GW-019).

## GG1-5. `gateway-compat` (nouveau workflow, ajouté à `ci-gate`)
Filtre de chemins : zone `gateway`, plus `docker-compose[^/]*\.yml$`, `frontend/docker/`, `docker/compat-runner/gateway-` et `.github/scripts/gateway-compose-check\.sh$`.
Pile jetable `-p taskora-ci-gateway`, profils `identity`, `board`, `attachment`, `notification`, `import` et `gateway`, clés de tranche sur leur service, secrets et clés générés par le job et masqués, aucune sortie Internet.

| Passe | État | Contenu |
|---|---|---|
| A | `legacy` | `./mvnw -B -ntp -pl gateway -am -Pcompat verify -DskipITs -Dtest=GatewayMirrorCompatTest -Dsurefire.failIfNoSpecifiedTests=false`, qui enregistre les réponses |
| B | `gateway:8080` | même classe, qui compare ; puis `GatewayMirrorScopeTest` et `GatewayRoutingCompatTest` |
| C | `gateway:8080`, puis chaque clé de tranche à `api:80` et retour | `GatewayRoutingCompatTest` : la gateway suit le fichier en 5 s au plus |
| D | retour à `legacy` | `GatewayRoutingCompatTest`, état initial retrouvé |

Gardes : `trap` de retour à `legacy` ; 0 test ignoré ; rapport de cette exécution ; aucun conteneur recréé entre A et D ; contrôle de fuite (jeton, e-mail semé, chaîne de requête) sur les journaux de `gateway` et de `web`. Artefacts : `gateway-compat-reports`, par passe, 7 jours.

## GG1-6. `gateway-e2e` (SC-GW-012)
Les configurations « tout sur les services » de `frontend.yml` et de `frontend-e2e-attachment-notif.yml` sont rejouées avec `API_GATEWAY_UPSTREAM=gateway:8080` : `@identity`, `@board`, `@attachment`, `@notif`. Déclenchement : zone `gateway` et lancement manuel. **Condition de mise en service, pas de fusion.**

## GG1-7. Mesures (hors PR, lancement manuel, sous le verrou Docker)
- **Latence, SC-GW-023** : séries alternées sans, avec, avec, sans gateway ; 1 000 requêtes par série après 500 de chauffe ; une lecture par service ; deux tours ; p50, p95 et p99 lus dans `rt=` du journal de `web`. Seuils sur l'écart : 5 ms en p95, 15 ms en p99.
- **Mémoire, SC-GW-022** : 10 envois et 10 téléchargements simultanés de 100 Mio, 10 fois ; relever `memory.peak`, redémarrages et codes de sortie. `mem_limit` = 1,3 × pic, arrondi aux 64 Mio supérieurs.
- Résultats à BackAli, qui les reporte dans G-ADR-15. Le script est versionné et n'écrit que des nombres.

## GG1-8. Répétition et mise en service
Ordre de travail §8. Runbook et ligne de `docs/ops/go-list.md` à écrire par Manuel après les réponses de l'utilisateur (U-G1-1 à 3). Mise en service seulement après T5 de board, T4 d'attachment et T3 de notification.
