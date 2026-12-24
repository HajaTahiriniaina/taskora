# Répétition RB0–RB9 de la bascule T2 de notification (24/12/2026)

REPETITION_T2=REUSSIE

- Run GitHub Actions [`51575050848`](https://github.com/HajaTahiriniaina/taskora/actions/runs/51575050848), workflow `rehearsal-notification-t2`, commit `68478a9` (PR #95) : trois tentatives vertes de suite sur ce même commit, 11:25 à 12:31 UTC, 0 échec (234 contrôles à la troisième, chiffres ci-dessous). Journaux : artefact `rehearsal-notification-t2` (14 jours). Ce passage remplace celui de `88b0320`, antérieur aux corrections de revue.
- Script : [rehearsal-notification-t2.sh](../ops/scripts/rehearsal-notification-t2.sh). Pile jetable `taskora-notif-t2-rehearsal` sur le runner, secrets et clés générés, détruite à la fin (0 conteneur, volume ou réseau restant).
- État de départ : `web`, `api`, `identity`, `board` et compose de `a2b018a` ; image de notification construite depuis `services/` du commit joué (celle que GO-N2 construit) ; identity et board T1–T5 basculées ; T1 basculée ensuite par `go-notification-t1.sh`.
- Service push **simulé** (nginx sous le nom `fcm.googleapis.com`, réseau interne sans route vers Internet). Aucun appel à un vrai service push.

## Résultats

| Étape | Contenu | Résultat |
|---|---|---|
| RB0 | Pile sans sortie réseau, jeu de référence, appareil abonné par Symfony | Réussie |
| RB1 | T1 par ses scripts ; porte « T1 conforme » (essai manquant, journal de web illisible, 5xx, `ERROR` de board, hausse de `V-N3` : arrêt « transmettre », aucun retour de T1 proposé ; journal de web perdu : `OUI` demandé, refusé sans terminal ou sur « non ») ; accord réseau (DRY sans question, sans terminal, « non ») ; VAPID refusé sans toucher à rien ; préparation rouge, interrompue (double Ctrl-C et HUP) et pile à moitié préparée : retour à l'état relevé sur le conteneur ; relance : « déjà faite » ; `COMPOSE_FILE` dans le `.env` jetable ; portes de la bascule | Réussie |
| RB2 | Hausse de `V-N5` : arrêt sans terminal ou sur « non », bascule sur `OUI` ; `go-notification-t2.sh` (DRY puis réel, 83 s) ; avant tout essai : `ESSAI INCOMPLET` (code 2, sans commande de retour) | Réussie |
| RB3 | Essai par l'API : clé publique inchangée, appareil abonné avant la bascule testé et reçu, activer, tester, désactiver, retirer un autre appareil, IDOR en 404, hôte inconnu en 400 ; contrôle conforme ; 410 : abonnement supprimé, contrôle vert ; 403 : contrôle rouge ; sortie perdue : contrôle rouge, rendue par la commande du plan §6 | Réussie |
| RB4 | Commande de retour affichée par le script : 0,31 s | Réussie |
| RB5 | Symfony voit les mêmes appareils (identifiant, empreinte, nom, dates), en retire un, en ajoute un ; les notifications restent créées | Réussie |
| RB6 | `verify=check` de notification : code 0 | Réussie |
| RB7 | Seconde bascule avec `COMPOSE_FILE` posé dans le `.env`, appareil abonné sous Symfony présent et testé, essai conforme | Réussie |
| RB8 | Journaux de notification et web : 0 clé, 0 point d'accès, 0 secret, 0 jeton, 0 e-mail ; sortie des scripts : 0 clé ; 0 `ERROR` de notification, 0 5xx | Réussie |
| Pannes | P1 notification arrêtée avant : refus au pré-contrôle. P2 Ctrl-C pendant la fenêtre : retour automatique. P4 second Ctrl-C et HUP pendant le retour : mené à terme. P3 notification arrêtée pendant la fenêtre : contrôles rouges, retour (54 s après l'arrêt) | Réussie |
| RB9 | `down -v` du projet jetable | Réussie |

## Défauts

- Run [`51565092822`](https://github.com/HajaTahiriniaina/taskora/actions/runs/51565092822), `55f4025`, rouge : le `verify` de la porte T1 échouait sur une paire VAPID incohérente du `.env`, avant le message qui la désigne. Corrigé dans `503b5f5`.
- Run [`51568651821`](https://github.com/HajaTahiriniaina/taskora/actions/runs/51568651821), `503b5f5`, une tentative verte puis rouge : après un Ctrl-C pendant la recréation sous pseudo-terminal, la préparation est restée bloquée 10 min après la ligne « Recreated » de `docker compose up`, sans lancer le retour. Cause supposée dans compose, non établie. Corrigé dans `68478a9` : la recréation est hors du groupe du terminal, le Ctrl-C prend effet quand elle est finie.
- Avant le premier run compté : deux avertissements shellcheck, corrigés dans `88b0320`.
- Aucun défaut du code Java observé.

## Limites

- Runner Linux : `sysctl`, `date` et `df` sont remplacés par des doublures ; la syntaxe macOS de ces appels, et bash 3.2, ne sont pas éprouvés ici (syntaxe seule vérifiée sur le Mac). Q7 (24 h sans redémarrage) est neutralisé.
- Les réponses « OUI » sont tapées par un pseudo-terminal de répétition : la question n'est pas éprouvée dans le Terminal de macOS (la seule fonction `confirme` l'a été à part, sur le Mac, sous bash 3.2 et pseudo-terminal).
- La commande du plan pour la sortie perdue est jouée avec la surcouche de répétition ajoutée à `COMPOSE_FILE`.
- Sur Linux, le `baseline.json` écrit par le conteneur n'est pas lisible par l'hôte : le détail « en hausse » de `check-notification-t2.sh` affiche `Permission denied` (sans effet sur le verdict, qui vient du code de `verify`). La porte « T1 conforme » lit sa référence par le conteneur et n'est pas concernée.
- Le service push est simulé : ni FCM, ni la réception d'une bannière par un navigateur, ni Apple ou Mozilla ne sont éprouvés. Le sens « Symfony envoie à un abonnement écrit par notification-service » ne l'est pas non plus (Symfony résout le service push sur sa boucle locale) : seule la lecture de la table l'est.
- La confiance TLS envers le simulateur passe par les propriétés système de la JVM ; la plage `11.213.7.0/24` est jugée publique par le filtre d'adresses.
- Les `.env` de production ne sont pas reproduits ; Symfony reçoit les clés par son environnement.
