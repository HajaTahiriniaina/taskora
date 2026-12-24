# Répétition RB0–RB9 de la bascule T1 de notification (24/12/2026)

REPETITION_T1=REUSSIE

- Run GitHub Actions [`51520004446`](https://github.com/HajaTahiriniaina/taskora/actions/runs/51520004446), workflow `rehearsal-notification-t1`, commit `ab651e7` (PR #92), 05:43 à 05:53 UTC. 11 étapes réussies, 0 échec. Journaux : artefact `rehearsal-notification-t1` (14 jours).
- Script : [rehearsal-notification-t1.sh](../ops/scripts/rehearsal-notification-t1.sh). Pile jetable `taskora-notif-t1-rehearsal` sur le runner, secrets générés, détruite à la fin (0 conteneur, volume ou réseau restant).
- État de départ : `web`, `api`, `identity`, `board` et compose de `a2b018a` ; image de notification construite depuis `e800cc2` (T0) ; identity et board T1–T5 basculées ; notification T1–T3 sur `api:80`. `frontend/` est identique entre `e800cc2` et `a2b018a`.
- Scripts joués tels quels, depuis une copie du dépôt : `mesures-notification-n1-n7`, `go-notification-n2`, `go-notification-t1`, `check-notification` (et `session`, `precontrole`, `check-t2`).

## Résultats

| Étape | Contenu | Résultat |
|---|---|---|
| RB0 | Pile dans l'état de la production, jeu de référence, référence `verify` de board | Réussie |
| RB1 | N1–N7 (dont verdict rouge sur type inconnu) ; portes : sans mesures, sans compte rendu, compte rendu sans verdict, image T0 ; GO-N2 (DRY, réel, retour d'image, rejoué) | Réussie |
| RB2 | `go-notification-t1.sh` (DRY puis réel, 74 s) ; contrôle « essai » refusé avant tout essai | Réussie |
| RB3 | Essai par l'API : ajout au tableau, assignation, commentaire, lecture, suppression, tout lire, 404 sur la notification d'autrui ; `check-notification.sh essai` conforme | Réussie |
| RB4 | Commande de retour affichée par le script : 0,28 s | Réussie |
| RB5 | Symfony relit les écritures de notification-service et écrit (lire, supprimer) ; marquer lue sans carte : 500 (EN1, attendu) | Réussie |
| RB6 | `verify=check` de notification et de board : code 0, V-N à 0 | Réussie |
| RB7 | Seconde bascule dans l'heure qui suit le 500 EN1, relecture des écritures de Symfony, EN1 corrigé, essai conforme | Réussie |
| RB8 | Journaux : 0 secret, 0 jeton, 0 e-mail (notification, web), 0 `ERROR` de notification, 0 5xx hors EN1 | Réussie |
| Pannes | P1 notification arrêtée avant : refus au pré-contrôle. P2 Ctrl-C pendant la fenêtre : retour automatique. P3 notification arrêtée pendant la fenêtre : contrôles rouges, retour automatique | Réussie |
| RB9 | `down -v` du projet jetable | Réussie |

Latence de `unread-count`, 200 requêtes en série, à titre indicatif (ce n'est pas SC-NOTIF-023) : Symfony p50 4,9 ms, p95 6,4 ms ; notification-service p50 2,3 ms, p95 3,1 ms.

## Défauts des scripts, corrigés

1. La porte « répétition » de `go-notification-t1.sh` acceptait tout fichier nommé `*notification-t1-rehearsal*.md`, quel que soit son résultat. Elle exige maintenant la ligne `REPETITION_T1=REUSSIE` dans `*repetition-notification-t1*.md`.
2. La porte « 0 × 5xx de la dernière heure » comptait les 500 de Symfony sur la lecture ou la suppression d'une notification sans carte (EN1), que T1 corrige : un seul bloquait la bascule pendant une heure, notamment après un retour arrière. Trouvé à la lecture et corrigé avant le premier run ; RB7 montre le cas (1 × 500 vu, porte verte). Ces seuls 500 (`POST /api/notifications/{id}/read`, `DELETE /api/notifications/{id}`) sont exclus ; tout autre 5xx bloque toujours. **Assouplissement d'une porte, à valider par Paul.**

Pour la répétition, le projet, le checkout et l'URL sont paramétrables (`TASKORA_PROJECT`, `TASKORA_CHECKOUT`, `TASKORA_URL`). Sans `TASKORA_PROJECT`, ces variables et `PRECONTROLE_MIN_H` sont ignorées : valeurs de production inchangées.

Aucun défaut du code Java observé.

## Limites

- Runner Linux : `sysctl`, `date` et `df` sont remplacés par des doublures ; la syntaxe macOS de ces appels n'est pas éprouvée ici. Le délai de 24 h sans redémarrage (Q7) est neutralisé sur la pile jetable.
- Volume de données minime ; `.env` de production non reproduits ; VAPID absent (aucun envoi).
- Le retour automatique de `go-notification-n2.sh` sur contrôle rouge n'a pas été provoqué (seule la commande de retour manuelle l'a été).
- P3 : `go-notification-t1.sh` ne juge qu'à la fin de sa fenêtre de 60 s. Si notification tombe dans la fenêtre, ses routes répondent 502 jusqu'au retour (53 s dans ce run).
