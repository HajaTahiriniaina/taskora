# Demande CI : e2e @tranches (FrontPierre, 28/12/2026)

Parcours exigés avant la mise en service de la gateway (SC-GW-012), absents jusqu'ici : ATTACHMENT_T3, NOTIFICATION_T2, IMPORT_T1 et IMPORT_T2. Joués par `gateway-e2e.yml`, toutes les tranches sur leurs services Spring.

| Configuration | `API_GATEWAY_UPSTREAM` | Tests |
|---|---|---|
| `tranches` | `gateway:8080`, preuve par le journal de la gateway | `@tranches`, puis `@convertisseur-arrete` |
| `tranches-legacy` | `legacy` (nginx direct) | les mêmes |

- **Doublures** : `docker/compat-runner/e2e-doubles.yml` et `e2e-doubles.sh`, un nginx en TLS qui répond pour `fcm.googleapis.com`, `api.trello.com` et `trello.com`. Recettes reprises des répétitions de notification T2 et d'import T1 (PR #99). Réseaux internes, contrôlés avant les tests ; clé, jeton et paire VAPID factices.
- **Preuve des doublures** : chacune doit avoir reçu les appels attendus (envoi chiffré accepté et refusé, compte vérifié et refusé, fichier copié et absent).
- **Convertisseur** : vrai Gotenberg. La panne est jouée en second, après `stop converter` et après la preuve de la gateway, qui n'admet aucun 502.
- **Dans le navigateur** : `PushManager` et la permission sont simulés, car un vrai abonnement appelle Google. La réception d'une bannière n'est donc pas couverte (SC-PUSH-009).
