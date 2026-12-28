# Répétition SC-NOTIF-039 de la bascule T3 de notification (24/12/2026)

REPETITION_T3=REUSSIE

- Run GitHub Actions [`52244636502`](https://github.com/HajaTahiriniaina/taskora/actions/runs/52244636502), workflow `rehearsal-notification-t3`, commit `42ec24e` (PR #100, `main` fusionnée avec le correctif des corps #109), joué le 28/12/2026 : **trois passages verts sur trois** (163 contrôles chacun, 0 échec). Journaux : artefacts `rehearsal-notification-t3-1` à `-3` (14 jours).
- Passage du 27/12 : run [`52132640047`](https://github.com/HajaTahiriniaina/taskora/actions/runs/52132640047), commit `078d068`, 140 contrôles ; les mesures ci-dessous sont les siennes.
- Passage précédent (24/12) : run [`51609907663`](https://github.com/HajaTahiriniaina/taskora/actions/runs/51609907663), commit `e027549`, 102 contrôles.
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

## Ajouts du 27/12 (retouches de la revue)

| Étape | Contrôle ajouté | Résultat |
|---|---|---|
| RB2 | Fonctions du plan jouées telles quelles : contrôle avant `notification` (rouge sans clé VAPID ou sans surcouche egress, aucune clé affichée) ; sondes arrêtées sur 401 et sur `000` ; `up -d --wait` | Réussie |
| RB3 | Seule la sonde d'`InternalNotificationController` dans `api` est écartée (porte et contrôle rouges pour un autre contrôleur ou pour `board`) ; V-N5 : avertissement en `essai`, rouge en `chaud` | Réussie |
| RB6 | Le retour dit qu'un message `FAILED` n'est pas rejoué | Réussie |
| RB7 | Message mis `FAILED`, rejoué par les commandes du plan : `DELIVERED`, 0 notification en plus | Réussie |

## Mesures (passages 1 / 2 / 3)

| Mesure | Valeur |
|---|---|
| Actions envoyées / acceptées | 578 / 574 ; 603 / 598 ; 608 / 603 |
| Événements rejoués vers chaque serveur | 584 ; 608 ; 613 |
| Bascule complète par le script | 81 / 83 / 83 s |
| Commande de retour | 0,29 / 0,31 / 0,31 s |
| Bannières toutes reprises après le retour | 53 / 50 / 53 s |
| Coupure de `board` vue par le client (déploiement commun) | 3,8 / 4,0 / 4,7 s |
| Recréations jusqu'au retour par `web` | `notification` 9 s, `api` 9 s, `web` 4 s, `board` 9 s |
| Délai action → notification (commentaire), p95 | 151 / 161 / 164 ms (max 283 ms) |

Les seules réponses 5xx sont pendant les recréations du déploiement commun et l'arrêt volontaire de `notification`.

## Défauts trouvés par la répétition

- Run [`51606976694`](https://github.com/HajaTahiriniaina/taskora/actions/runs/51606976694) : lint (variables inutilisées dans le script de répétition). Corrigé.
- Run [`51608239325`](https://github.com/HajaTahiriniaina/taskora/actions/runs/51608239325) : la porte « 0 `ERROR` » refusait la bascule. Une sonde `{}` rejetée en 400 par Symfony écrit `Uncaught PHP Exception` dans le journal d'`api` : en production, les sondes du déploiement commun auraient fermé la porte pendant une heure. Les scripts de T3 écartent cette seule ligne (`e027549`). **Les portes des tranches suivantes qui comptent `Uncaught` pour `api` doivent faire de même.**

## Limites

- Service push simulé : la réception d'une bannière réelle relève de l'essai.
- Images du commit joué dès le départ : le remplacement des images en production relève de la répétition du déploiement commun.
