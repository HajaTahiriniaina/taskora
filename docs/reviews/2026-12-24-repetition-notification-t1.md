# Répétition RB0–RB9 de la bascule T1 de notification (24/12/2026)

REPETITION_T1=REUSSIE

- Run GitHub Actions [`51541187933`](https://github.com/HajaTahiriniaina/taskora/actions/runs/51541187933), workflow `rehearsal-notification-t1`, commit `2b2461a` (PR #92) : trois tentatives vertes de suite sur ce même commit, 08:00 à 08:39 UTC, 0 échec à chacune. Chiffres ci-dessous : troisième tentative. Journaux : artefact `rehearsal-notification-t1` (14 jours). Il remplace le run `51534723477` (`57f57de`).
- Script : [rehearsal-notification-t1.sh](../ops/scripts/rehearsal-notification-t1.sh). Pile jetable `taskora-notif-t1-rehearsal` sur le runner, secrets générés, détruite à la fin (0 conteneur, volume ou réseau restant).
- État de départ : `web`, `api`, `identity`, `board` et compose de `a2b018a` ; image de notification construite depuis `e800cc2` (T0) ; identity et board T1–T5 basculées ; notification T1–T3 sur `api:80`. `frontend/` est identique entre `e800cc2` et `a2b018a`.
- Scripts joués tels quels, depuis une copie du dépôt : `mesures-notification-n1-n7`, `go-notification-n2`, `go-notification-t1`, `check-notification` (et `session`, `precontrole`, `check-t2`).

## Résultats

| Étape | Contenu | Résultat |
|---|---|---|
| RB0 | Pile dans l'état de la production, jeu de référence, référence `verify` de board | Réussie |
| RB1 | N1–N7 (dont verdict rouge sur type inconnu) ; portes : sans mesures, sans compte rendu, compte rendu sans verdict, image T0 ; GO-N2 (DRY, réel, retour d'image manuel, rejoué) ; retour automatique de GO-N2 sur contrôle rouge, `docker logs` en échec ou vide, et double Ctrl-C avec HUP après le changement d'image ; porte fermée, manque nommé en clair, si `docker logs` de web ou de board échoue ; GO-N2 refusé avec la commande de mise à jour du worktree quand `services/` diffère de `main` | Réussie |
| RB2 | `go-notification-t1.sh` (DRY puis réel, 78 s) ; avant tout essai : `ESSAI INCOMPLET` (code 2, sans commande de retour) ; essai incomplet avec une vraie erreur : NON CONFORME et commande de retour ; rappel du `.env` avec la commande de retour | Réussie |
| RB3 | Essai par l'API : ajout au tableau, assignation, commentaire, lecture, suppression, tout lire, 404 sur la notification d'autrui ; `check-notification.sh essai` conforme ; NON CONFORME (avec la commande de retour) si `docker logs` de web ou de notification échoue | Réussie |
| RB4 | Commande de retour affichée par le script : 0,34 s | Réussie |
| RB5 | Symfony relit les écritures de notification-service et écrit (lire, supprimer) ; marquer lue sans carte : 500 (EN1, attendu) | Réussie |
| RB6 | `verify=check` de notification et de board : code 0, V-N à 0 | Réussie |
| RB7 | Seconde bascule dans l'heure qui suit le 500 EN1 (1 exclu, affiché), aucune exclusion une fois T1 basculée, relecture des écritures de Symfony, EN1 corrigé, essai conforme | Réussie |
| RB8 | Journaux : 0 secret, 0 jeton, 0 e-mail (notification, web), 0 `ERROR` de notification, 0 5xx hors EN1 | Réussie |
| Pannes | P1 notification arrêtée avant : refus au pré-contrôle. P2 Ctrl-C pendant la fenêtre : retour automatique. P4 second Ctrl-C et HUP pendant la commande de retour : retour mené à terme. P3 notification arrêtée pendant la fenêtre : contrôles rouges, retour automatique. Retour d'image affiché par GO-N2 joué avec T1 routée : amont remis sur `api:80` | Réussie |
| RB9 | `down -v` du projet jetable | Réussie |

Latence de `unread-count`, 200 requêtes en série, à titre indicatif (ce n'est pas SC-NOTIF-023) : Symfony p50 5,7 ms, p95 7,1 ms ; notification-service p50 2,6 ms, p95 3,2 ms.

## Défauts des scripts, corrigés

1. La porte « répétition » de `go-notification-t1.sh` acceptait tout fichier nommé `*notification-t1-rehearsal*.md`, quel que soit son résultat. Elle exige maintenant la ligne `REPETITION_T1=REUSSIE` dans `*repetition-notification-t1*.md`.
2. La porte « 0 × 5xx de la dernière heure » comptait les 500 de Symfony sur la lecture ou la suppression d'une notification sans carte (EN1), que T1 corrige : un seul bloquait la bascule pendant une heure, notamment après un retour arrière. Trouvé à la lecture et corrigé avant le premier run ; RB7 montre le cas (1 × 500 vu, porte verte). Ces seuls 500 (`POST /api/notifications/{id}/read`, `DELETE /api/notifications/{id}`) sont exclus ; tout autre 5xx bloque toujours. Assouplissement accepté par Paul à trois conditions : routes et méthodes exactes, seulement tant que Symfony sert T1, nombre exclu affiché.

3. Revue (PR #92) : un second Ctrl-C ou la fermeture du terminal interrompait le retour de T1 ; GO-N2 n'avait aucun `trap` ; la commande de retour d'image cassait les notifications si T1 était basculée ; `docker logs` en échec ou vide et des sondes sans requête passaient au vert ; chemins à jeton affichés ; sauvegarde écrasée au rejeu. Tous corrigés ; lecture d'une hausse de V-N4 ou V-N5 et blocage sur `hachage_faux` écrits au plan.

4. Run `51537055836` (`6d8e694`, mêmes scripts que le run vert `57f57de`) rouge en RB7 : `check-t2.sh` affichait « pas api:80 » alors que l'amont T1 était `api:80`. Sous `pipefail`, `grep -q` ferme le tube au premier résultat et `docker exec`, qui écrit encore, meurt de SIGPIPE : échec intermittent, possible en production. Reproduit sur le Mac avec un faux `docker` qui écrit encore après la ligne cherchée (codes 141 puis 0). Tous les tubes vers `grep -q` des scripts de la bascule passent par une variable ; un amont illisible est dit « illisible » ; les identifiants, la date de démarrage de la machine et les `docker logs` illisibles ne passent plus au vert. `check-tubes.sh`, joué par le job de répétition, refuse un nouveau tube de ce type.

Hors CI, sur le Mac (bash 3.2, `docker` et `curl` factices) : les scripts de `c17271d` rendent « RETOUR NON CONFIRME » au double Ctrl-C ; les scripts corrigés confirment le retour de T1 et de GO-N2.

Pour la répétition, le projet, le checkout et l'URL sont paramétrables (`TASKORA_PROJECT`, `TASKORA_CHECKOUT`, `TASKORA_URL`). Sans `TASKORA_PROJECT`, ces variables et `PRECONTROLE_MIN_H` sont ignorées : valeurs de production inchangées.

Aucun défaut du code Java observé.

## Limites

- Runner Linux : `sysctl`, `date` et `df` sont remplacés par des doublures ; la syntaxe macOS de ces appels n'est pas éprouvée ici. Le délai de 24 h sans redémarrage (Q7) est neutralisé sur la pile jetable.
- Volume de données minime ; `.env` de production non reproduits ; VAPID absent (aucun envoi).
- Les pannes de `docker logs`, le contrôle rouge de GO-N2 et la lenteur de la commande de retour sont provoqués par une doublure de `docker` placée devant les scripts de go. La fermeture du terminal est simulée par SIGHUP, sans coupure de la sortie.
- Exclusion EN1 : elle se décide sur l'amont lu au moment du contrôle (le journal de web ne dit pas qui a répondu). Après un retour arrière, un 500 de notification-service sur ces deux routes, émis dans l'heure pendant que T1 était routée, serait exclu aussi.
- P3 : `go-notification-t1.sh` ne juge qu'à la fin de sa fenêtre de 60 s. Si notification tombe dans la fenêtre, ses routes répondent 502 jusqu'au retour (54 s dans ce run).
