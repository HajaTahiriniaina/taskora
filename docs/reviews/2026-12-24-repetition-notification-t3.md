# Répétition SC-NOTIF-039 de la bascule T3 de notification (24/12/2026)

REPETITION_T3=REUSSIE

- Run GitHub Actions [`51609907663`](https://github.com/HajaTahiriniaina/taskora/actions/runs/51609907663), workflow `rehearsal-notification-t3`, commit `e027549` (PR #100) : **trois passages verts sur trois** (102 contrôles chacun, 0 échec), 14 à 16 min par passage. Journaux : artefacts `rehearsal-notification-t3-1` à `-3` (14 jours).
- Script : [rehearsal-notification-t3.sh](../ops/scripts/rehearsal-notification-t3.sh). Pile jetable `taskora-notif-t3-rehearsal` sur le runner, secrets et clés générés, détruite à la fin (0 conteneur, volume ou réseau restant).
- État de départ : images du commit joué, identity, board T1–T5, notification T1 et T2 basculées ; `board` appelle Symfony, `api` sans le second secret. Service push **simulé**.

## Résultats

| Étape | Contenu | Résultat |
|---|---|---|
| RB0 | Pile d'avant T3 | Réussie |
| RB1 | Essai de T2 par l'API ; portes fermées sans compte rendu et avant le déploiement commun | Réussie |
| RB2 | Déploiement commun sous charge : `api` sans le second secret → 401 ; trois sondes 400 ; `board` recréé ; appels servis par `api` via 8088 | Réussie |
| RB3 | Refus sans terminal ; `go-notification-t3.sh` (DRY puis réel) sous charge ; `ESSAI INCOMPLET` avant les gestes, conforme après | Réussie |
| RB4 | Service push en panne (503), 20 bannières en attente, retour par la commande affichée : toutes parties, `FAILED = 0` | Réussie |
| RB5 | Seconde bascule et essai | Réussie |
| RB6 | Ctrl-C, second Ctrl-C et HUP pendant le retour, `notification` arrêtée pendant la fenêtre : retour automatique à chaque fois | Réussie |
| RB7 | Rejeu de tous les événements livrés, vers Symfony puis vers `notification` : 0 notification et 0 bannière en plus, `FAILED = 0` | Réussie |
| RB8 | 0 perdue, 0 en double ; journaux sans secret, clé, point d'accès ni jeton ; `push-drain=send` code 0 | Réussie |
| RB9 | `down -v` du projet jetable | Réussie |

## Mesures (passages 1 / 2 / 3)

| Mesure | Valeur |
|---|---|
| Actions envoyées / acceptées | 598 / 593 ; 567 / 561 ; 572 / 566 |
| Événements rejoués vers chaque serveur | 601 ; 569 ; 574 |
| Bascule complète par le script | 86 / 83 / 85 s |
| Commande de retour | 0,39 / 0,32 / 0,35 s |
| Bannières toutes reprises après le retour | 53 / 53 / 50 s |
| Coupure de `board` vue par le client (déploiement commun) | 5,2 / 4,5 / 4,8 s |
| Recréations jusqu'au retour par `web` | `notification` 9 à 14 s, `api` 9 s, `web` 4 s, `board` 9 à 14 s |
| Délai action → notification (commentaire), p95 | 168 / 162 / 167 ms (max 268 ms) |

Les seules réponses 5xx sont pendant les recréations du déploiement commun et l'arrêt volontaire de `notification`.

## Défauts trouvés par la répétition

- Run [`51606976694`](https://github.com/HajaTahiriniaina/taskora/actions/runs/51606976694) : lint (variables inutilisées dans le script de répétition). Corrigé.
- Run [`51608239325`](https://github.com/HajaTahiriniaina/taskora/actions/runs/51608239325) : la porte « 0 `ERROR` » refusait la bascule. Une sonde `{}` rejetée en 400 par Symfony écrit `Uncaught PHP Exception` dans le journal d'`api` : en production, les sondes du déploiement commun auraient fermé la porte pendant une heure. Les scripts de T3 écartent cette seule ligne (`e027549`). **Les portes des tranches suivantes qui comptent `Uncaught` pour `api` doivent faire de même.**

## Limites

- Service push simulé : la réception d'une bannière réelle relève de l'essai.
- Images du commit joué dès le départ : le remplacement des images en production relève de la répétition du déploiement commun.
