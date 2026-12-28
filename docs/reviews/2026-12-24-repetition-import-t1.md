# Répétition RB0–RB9 de la bascule T1 d'import-service (SC-IMPORT-052, 24/12, rejouée le 28/12/2026)

REPETITION_IMPORT_T1=REUSSIE
REPETITION_IMPORT_T1_COMMIT=16946a84b529a5e5fc88320e845e84dbbf310c60

- **Run en vigueur** : [`52306432891`](https://github.com/HajaTahiriniaina/taskora/actions/runs/52306432891), commit gelé du déploiement commun `16946a8`, 28/12 : trois passages verts au premier essai, 202 contrôles et 0 échec chacun.
- Run précédent [`52261219517`](https://github.com/HajaTahiriniaina/taskora/actions/runs/52261219517), commit `03d7225` (PR #99), 28/12 : trois passages verts, 202 contrôles et 0 échec chacun. Il ajoute : porte et contrôle avec les 503 « import en cours » retranchés des 5xx, import bloqué rouge ; refus comptés par heure glissante (quatre étalés sur cinq heures : vert) ; à chaud, import en cours attendu avant d'être jugé bloqué (abouti pendant l'attente : vert ; jamais abouti : rouge au bout de la borne).
- Run antérieur [`52244619774`](https://github.com/HajaTahiriniaina/taskora/actions/runs/52244619774), workflow `rehearsal-import-t1`, commit `282dcc1` (PR #99, `main` fusionnée avec le correctif des corps #109), joué le 28/12 : trois passages verts sur ce même commit, 191 contrôles et 0 échec chacun. Journaux : artefacts `rehearsal-import-t1-1` à `-3` (14 jours).
- Passage précédent : run [`52135084610`](https://github.com/HajaTahiriniaina/taskora/actions/runs/52135084610), commit `d98ecba`, 169 contrôles.
- Script : [rehearsal-import-t1.sh](../ops/scripts/rehearsal-import-t1.sh). Pile jetable `taskora-import-rehearsal` sur le runner, secrets générés, détruite à la fin (0 conteneur, volume ou réseau restant).
- État de départ : images et compose de `a2b018a` ; identity, board T1–T5 et notification T1 basculées. La mise en place joue la part du déploiement commun qui concerne l'import. Le « checkout de production » est un clone git.
- Trello **simulé** (nginx sous les noms `api.trello.com` et `trello.com`, réseau interne sans route vers Internet), joint par import-service et par Symfony ; il refuse en 401 une clé inconnue et sert des fichiers factices. Aucun appel à Trello.

## Résultats

| Étape | Contenu | Résultat |
|---|---|---|
| RB0 | Pile de départ, référence `verify` de board ; la bascule refuse (import-service absent) | Réussie |
| RB1 | Compte `import` par `db-init` sans toucher au compte board, puis `GRANT INSERT` seul (2 lignes de `diff`) ; api, board, web recréés (16 s) ; clés `IMPORT_*` à `api:80` ; portes refusées : sans compte rendu ou sans verdict, sans sortie réseau, sans le droit `INSERT`, `BOARD_GRANT_TRELLO_IMPORT=off`, board à 768 Mio, mémoire de Docker à 7,65 Gio ou illisible, compte rendu sans commit ou d'un autre commit, fichier non commité dans `frontend/`, 503 rendu tout de suite sur l'import | Réussie |
| RB2 | Bascule avec un envoi lent (19,7 à 19,9 s) en cours et des imports en boucle : envoi lent servi par Symfony, 27 ou 28 imports répartis entre Symfony et import-service, aucun refusé, perdu ni doublé ; routes de T2 restées sur Symfony | Réussie |
| RB3 | Un autre tableau ouvert : essai incomplet. Essai par l'API : petit export, tableau importé ouvert, fichiers en attente lus par Symfony, export refusé en 400, « Vérifier » avec de faux identifiants refusé en 422 ; contrôle conforme ; « Vérifier » à travers la sortie réseau ; manque de mémoire injecté : rouge. Copie par Symfony des fichiers d'un tableau importé par import-service : tous copiés, en base et relus. Second import pendant un envoi lent : 503 après 20,0 s, compté à part, contrôle conforme ; 503 immédiat, d'un autre corps, d'une autre route, et 502 : rouges | Réussie |
| RB4 | Commande de retour affichée par le script : 0,5 s ; tableau importé par import-service lu à l'identique par board-service et par Symfony | Réussie |
| RB5 | Symfony retire les fichiers en attente de ce tableau (« laisser sur Trello ») et importe à nouveau | Réussie |
| RB6 | `verify=check` d'import et de board : code 0 | Réussie |
| RB7 | Seconde bascule (87 à 88 s, portes, sauvegarde et contrôles compris), essai conforme ; la porte d'état admet le 503 d'import en cours de RB3 et l'affiche à part | Réussie |
| RB8 | Journaux : 0 secret, clé ou jeton Trello, 0 jeton d'accès, 0 e-mail (import, web), 0 titre d'export (import, board, web) ; 0 `ERROR` d'import ; un seul 5xx, le 503 d'import en cours de RB3 | Réussie |
| Pannes | P1 import arrêté avant : refus. P2 Ctrl-C, P3 double Ctrl-C et HUP : retour mené à terme. P4 import arrêté pendant la fenêtre : retour automatique (57 à 58 s après l'arrêt). P5 import arrêté une fois basculé : 502, rien d'écrit, contrôle rouge, retour puis import par Symfony. P6 board arrêté une fois basculé : 500, ni tableau ni reçu ; retour : Symfony importe sans board | Réussie |
| RB9 | `down -v` du projet jetable | Réussie |

## Défauts

- Run `52236594672`, `3b80084` : un échec par passage en RB1, l'assertion ajoutée sur `claim` de `session.sh` attendait un 200 pour un `userId` inconnu, alors que la réponse prévue est 404 « Utilisateur introuvable. ». `claim` et `session.sh` étaient corrects ; assertion corrigée (`babb9d9`).
- Run `51606866774` : `notification` jamais « healthy » (deux secrets de la pile de départ non générés par la répétition). Corrigé dans `215eb88`.
- Run `51609729778`, `215eb88` : la bascule refusait à tort sur la ligne de démarrage de la JVM `Picked up JAVA_TOOL_OPTIONS: … +ExitOnOutOfMemoryError`. Elle aurait fait de même en production juste après le DC. Corrigé dans `383c6d2` (go, check et mesure de mémoire cherchent `java.lang.OutOfMemoryError`).
- Run `52132886800`, `b58fb29` : un échec par passage en RB3, le contrôle comptant le 400 que Symfony journalise en « Uncaught » (étape de répétition déplacée après les contrôles, `d98ecba`).
- Aucun défaut du code Java observé.

## Limites

- Le DC sans import, puis l'ajout différé d'`import`, ne sont pas joués tels quels.
- Symfony journalise tout 4xx levé par exception en « Uncaught » (niveau `ERROR`) : un tel 400 ou 404 d'un utilisateur sur une route Symfony après T0 rougit le contrôle (et, pendant la fenêtre, déclenche le retour).

- Runner Linux : `sysctl`, `date` et `df` sont remplacés par des doublures ; la syntaxe macOS et bash 3.2 ne sont pas éprouvés ici (syntaxe seule vérifiée sur le Mac). La règle des 24 h sans redémarrage de Docker est neutralisée.
- « Réponse de board perdue » (§9) n'est pas jouée : couverte par les tests d'intégration (SC-IMPORT-044).
- Le déploiement commun entier n'est pas joué : seule la part de l'import.
- Trello est simulé ; l'essai est joué par l'API et non dans un navigateur ; le transfert des fichiers joué est celui de Symfony, pas T2.
- La confiance TLS envers le simulateur passe par les propriétés système de la JVM ; la plage `11.214.7.0/24` est jugée publique par le filtre d'adresses.
