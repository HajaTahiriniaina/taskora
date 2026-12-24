# Répétition RB0–RB9 de la bascule T1 d'import-service (SC-IMPORT-052, 24/12/2026)

REPETITION_IMPORT_T1=REUSSIE

- Run GitHub Actions [`51610856908`](https://github.com/HajaTahiriniaina/taskora/actions/runs/51610856908), workflow `rehearsal-import-t1`, commit `383c6d2` (PR #99) : trois passages verts sur ce même commit, 0 échec (130 contrôles au premier). Journaux : artefacts `rehearsal-import-t1-1` à `-3` (14 jours).
- Script : [rehearsal-import-t1.sh](../ops/scripts/rehearsal-import-t1.sh). Pile jetable `taskora-import-rehearsal` sur le runner, secrets générés, détruite à la fin (0 conteneur, volume ou réseau restant).
- État de départ : images et compose de `a2b018a` ; identity, board T1–T5 et notification T1 basculées. La mise en place joue la part du déploiement commun qui concerne l'import.
- Trello **simulé** (nginx sous les noms `api.trello.com` et `trello.com`, réseau interne sans route vers Internet). Aucun appel à Trello.

## Résultats

| Étape | Contenu | Résultat |
|---|---|---|
| RB0 | Pile de départ, référence `verify` de board ; la bascule refuse (import-service absent) | Réussie |
| RB1 | Compte `import` par `db-init` sans toucher au compte board, puis `GRANT INSERT` seul (2 lignes de `diff`) ; api, board, web recréés (14 s) ; clés `IMPORT_*` à `api:80` ; portes refusées : sans compte rendu ou sans verdict, sans sortie réseau, sans le droit `INSERT`, `BOARD_GRANT_TRELLO_IMPORT=off`, board à 768 Mio | Réussie |
| RB2 | Bascule avec un envoi lent (19,6 s) en cours et des imports en boucle : envoi lent servi par Symfony, 27 imports dont 8 par Symfony et 19 par import-service, aucun refusé, perdu ni doublé ; routes de T2 restées sur Symfony | Réussie |
| RB3 | Essai par l'API : petit export, tableau ouvert, fichiers en attente lus par Symfony, export refusé en 400 ; contrôle conforme ; « Vérifier » à travers la sortie réseau ; manque de mémoire injecté dans le journal : contrôle rouge | Réussie |
| RB4 | Commande de retour affichée par le script : 0,3 s ; tableau importé par import-service lu à l'identique par board-service et par Symfony | Réussie |
| RB5 | Symfony retire les fichiers en attente de ce tableau (« laisser sur Trello ») et importe à nouveau | Réussie |
| RB6 | `verify=check` d'import et de board : code 0 | Réussie |
| RB7 | Seconde bascule (83 à 86 s, portes, sauvegarde et contrôles compris), essai conforme | Réussie |
| RB8 | Journaux : 0 secret, clé ou jeton Trello, 0 jeton d'accès, 0 e-mail (import, web), 0 titre d'export (import, board, web) ; 0 `ERROR` d'import, 0 5xx | Réussie |
| Pannes | P1 import arrêté avant : refus. P2 Ctrl-C, P3 double Ctrl-C et HUP : retour mené à terme. P4 import arrêté pendant la fenêtre : retour automatique (57 s après l'arrêt). P5 import arrêté une fois basculé : 502, rien d'écrit, contrôle rouge, retour puis import par Symfony. P6 board arrêté une fois basculé : 500, ni tableau ni reçu ; retour : Symfony importe sans board | Réussie |
| RB9 | `down -v` du projet jetable | Réussie |

## Défauts

- Run `51606866774` : `notification` jamais « healthy » (deux secrets de la pile de départ non générés par la répétition). Corrigé dans `215eb88`.
- Run `51609729778`, `215eb88` : la bascule refusait à tort sur la ligne de démarrage de la JVM `Picked up JAVA_TOOL_OPTIONS: … +ExitOnOutOfMemoryError`. Elle aurait fait de même en production juste après le DC. Corrigé dans `383c6d2` (go, check et mesure de mémoire cherchent `java.lang.OutOfMemoryError`).
- Aucun défaut du code Java observé.

## Limites

- Runner Linux : `sysctl`, `date` et `df` sont remplacés par des doublures ; la syntaxe macOS et bash 3.2 ne sont pas éprouvés ici (syntaxe seule vérifiée sur le Mac). La règle des 24 h sans redémarrage de Docker est neutralisée.
- « Réponse de board perdue » (§9) n'est pas jouée : couverte par les tests d'intégration (SC-IMPORT-044).
- Le déploiement commun entier n'est pas joué : seule la part de l'import.
- Trello est simulé ; l'essai est joué par l'API et non dans un navigateur ; le transfert des fichiers (T2) n'est pas joué au-delà du refus d'identifiants mal formés.
- La confiance TLS envers le simulateur passe par les propriétés système de la JVM ; la plage `11.214.7.0/24` est jugée publique par le filtre d'adresses.
