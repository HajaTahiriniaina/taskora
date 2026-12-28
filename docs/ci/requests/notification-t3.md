# Demande CI — notification-service, tranche T3 (BackAli → Manuel, 22/12/2026)

Ordre de travail : [phase-5-notification-workorder-t3.md](../../specs/phase-5-notification-workorder-t3.md) (lot E, §8) ; ADR N-ADR-13. Les jobs `notification-service`, `notification-security`, `notification-quality`, ceux de board-service et les tests PHPUnit gardent leurs commandes et leurs seuils : les tests de T3 y tournent d'eux-mêmes. Service push toujours **simulé**, aucun réseau `push_egress` en CI, aucun `.env` lu.

## NT0-T3. Infrastructure à livrer (lot E)
1. `frontend/nginx.conf`, écoute 8088 : `location = /internal/notifications`, copie du claim : POST seul (sinon 404 JSON), URI fixe sans chaîne de requête, `set $notification_internal_upstream "http://$upstream_notification_t3"`, délais 1 s/5 s/5 s, `proxy_next_upstream off`, corps de 16 Kio hérité. `location /` reste à 404 ; écoute 80 inchangée.
2. `docker-compose.yml`, **vides par défaut** (`${…:-}`) : `api` reçoit `INTERNAL_SECRET_BOARD_TO_NOTIFICATION` ; `board` reçoit `NOTIFICATION_INTERNAL_URL` et `INTERNAL_SECRET_BOARD_TO_NOTIFICATION` ; `notification` reçoit `NOTIFICATION_PUSH_RELAY_ENABLED` (défaut `true`). `.env.example` : noms et commentaires, aucune valeur.
3. `frontend/docker/tests/nginx-routing-notification-internal.sh` (SC-NOTIF-036), sur le modèle de `nginx-routing-attachment-notification.sh`, branché dans le même job.
4. `.github/scripts/notification-compose-check.sh` : secrets et URL présents dans les seuls services prévus ; variables vides → configuration valide ; écoute 8088 jamais publiée par le fichier principal.

## NT1-T3. Passes de `notification-compat`
Secrets synthétiques générés dans le job, masqués, détruits avec la pile. `board` et `api` reçoivent le nouveau secret, `NOTIFICATION_INTERNAL_URL=http://web:8088`.

| Passe | Amont T3 | Classes |
|---|---|---|
| **A3** | `api:80` | `T3MirrorCompatibilityTest`, `T3MirrorScopeTest`, `CrossReceiptCompatTest` (amonts appelés directement) |
| **B3** | `notification:8080` (avec `trap` de retour) | `NotificationRoutingT3CompatTest`, `NotificationRoutingCompatTest`, et un parcours board → outbox → `web:8088` |
| **C3** | retour à `api:80` | `NotificationRoutingT3CompatTest`, `NotificationRoutingCompatTest` |

- `ClaimFixedAddressCompatTest` de board est rejoué dans sa passe actuelle après la modification autorisée.
- **Gardes** : par classe, rapport de cette exécution, 0 ignoré, 0 échec ; `T3MirrorCompatibilityTest` ≥ 40 cas, `NotificationRoutingT3CompatTest` ≥ 8 ; aucun conteneur recréé entre A3 et C3 ; à la fin, outbox `symfony-notifications` `PENDING = 0` et `FAILED = 0`.
- **Contrôle de fuite** : aucun message semé (préfixe `t3-compat-`), secret, endpoint, `p256dh`, `auth` ni `vapid t=` dans les journaux d'`api`, `board`, `web` et `notification`.
- **Artefacts** : `notification-compat-reports`, suffixe par passe.

## NT2-T3. Répétition et bascule (hors CI de PR)
- Répétition SC-NOTIF-039 sur pile jetable, dans l'ordre du §8 de l'ordre de travail, une action par seconde. À mesurer : durée de la coupure de `board`, délai action → notification, 5xx par commutation, durée de vidage de la file au retour.
- Contre-épreuve sur pile jetable : `api` sans le nouveau secret → la sonde de l'étape 4 répond 401 et la procédure s'arrête **avant** la recréation de `board`.
- `push-drain` : `docker compose … run --rm --no-deps -T notification …`, surcouche egress incluse, jamais `exec`.
- Runbook et ligne de `docs/ops/go-list.md` (n° 14) : à écrire par Manuel après les décisions D-NOTIF-T3-2 à T3-5.

## Suites (Manuel, 23/12/2026)
- Passe **A3-VAPID** ajoutée à `notification-compat` : `T3MirrorCompatibilityTest` rejouée avec la paire synthétique ; le job exige `configured=true` des deux côtés et au moins 500 lignes ajoutées à la file.
- NT2-T3 : [script de répétition](../../ops/scripts/rehearsal-notification-t3.sh) et [plan de bascule](../../ops/plan-deploiement-notification-T3.md). Répétition **non lancée**.
- 24/12/2026 : répétition SC-NOTIF-039 en CI (workflow `rehearsal-notification-t3`, trois passages) et scripts `go-notification-t3.sh`, `check-notification-t3.sh` ; `push-drain=abandon` n'y est plus rejoué (couvert par `PushDrainCommandIT`).
