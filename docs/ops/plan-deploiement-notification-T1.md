# Plan notification-service : mesures N1–N7, VAPID, bascule de T1 (lecture et marquage) et retour arrière

> **Surveillance (D-SURV-ESSAI, 23/12/2026)** : les échéances T+1 h, T+4 h et 48 h ci-dessous ne s'appliquent plus. Tranche conforme = contrôles à chaud verts, essai réel après la bascule, puis `check` complet vert. Sans essai, pas de tranche suivante.

Auteur : Manuel-ops, 16/12/2026. Statut : **plan, rien n'est lancé**. Références : [cadrage de la phase 5](../specs/phase-5-notification-cadrage.md) §7, §8, §10, [décisions D-NOTIF-8 à 10](../specs/decisions.md), [déploiement de T0 du 15/12](../reviews/2026-12-15-notification-t0-deploiement.md), [runbook board T2–T5](runbook-bascule-board-T2-T5.md) (pré-contrôle Q7, seuil, conventions). **Liste des go : [go-list.md](go-list.md).**

## 0. État au 23/12/2026 (relu contre le dépôt et les comptes rendus ; la production n'a pas été interrogée)

**Ce qui est fait**
- T1 (puis T2 et T3) fusionnés dans `main` (PR #60, #66, #71, #77) ; `--notification.verify=baseline|check` existe (code 0, 2 hausse, 1 erreur). Miroir et e2e `@notif` sur `notification-t1` en CI (e2e : run `51347997646`, succès).
- T0 déployée le 15/12 : compte, schéma `notification` (`push_delivery`, `scheduler_lock`) et droits, dont `UPDATE (is_read)`. Aucune migration ni droit nouveau pour notification depuis.
- Le checkout de production `a2b018a` route déjà `NOTIFICATION_T1_UPSTREAM` : `frontend/nginx.conf` (`^/api/notifications(/.*)?$`) et `frontend/docker/taskora-upstream` (clé et valeur `notification:8080` admises). `web` n'a pas à être reconstruit. Les clés `IMPORT_*` n'y existent pas.
- Board T1 à T5 basculée ; aucune tranche d'attachment routée.

**Ce qui bloque la bascule**
1. **L'image de `notification` en service est celle de T0** (`147b0718e9b0`, depuis `e800cc2`, d'après le compte rendu du 15/12) : sans routes. **GO-N2 à faire** (§3).
2. **Mesures N1 à N7 jamais faites** (GO-N1, §2).
3. **Répétition RB0 à RB9 de T1 jamais faite** : ni script ni compte rendu (critère de bascule du cadrage §7.1). Script : `scripts/rehearsal-notification-t1.sh`, joué en CI (`rehearsal-notification-t1.yml`). `go-notification-t1.sh` refuse sans compte rendu `docs/reviews/*repetition-notification-t1*.md` portant la ligne `REPETITION_T1=REUSSIE`, sauf dispense explicite de l'utilisateur (`SANS_REPETITION=1`).
4. **Latence SC-NOTIF-023 non mesurée** (`docker/compat-runner/notification-t1-measure.sh`, pile jetable, environ 25 min) : aucun relevé. Non contrôlée par le script.

**À savoir**
- Symfony en production vient de `a2b018a` : il ne contient **pas** le correctif d'EN1 et EN2 (PR #54, fusionnée le 16/12). Aujourd'hui, marquer lue ou supprimer une notification sans carte répond 500 ; **après un retour arrière, ce défaut revient**.
- Les notifications restent créées par Symfony (T3 non basculée) ; T1 ne change que la lecture, le marquage et la suppression.

## 1. VAPID : ce que l'utilisateur fournit (T2, pas T1)

**Aucun agent ne lit `backend/.env` ni le `.env` racine.** Pour T1 (lecture et marquage, aucun appel sortant) **aucune clé VAPID n'est nécessaire**. Elles le sont avant **T2** (appareils Web Push) :
- **Q-N1** : VAPID est-il configuré en exploitation ? (`GET /api/push` d'un compte connecté renvoie `configured: true`).
- **Q-N2** : l'utilisateur place dans le `.env` racine `NOTIFICATION_VAPID_PUBLIC_KEY`, `NOTIFICATION_VAPID_PRIVATE_KEY`, `NOTIFICATION_VAPID_SUBJECT` (mêmes valeurs que `VAPID_*` de `backend/.env`, que Symfony utilise) ; puis recréation du seul service : `docker compose --profile notification up -d --no-deps notification`. Contrôle sans lire la valeur : empreinte de la clé publique renvoyée par notification-service = celle de `GET /api/push` servi par Symfony (SC-NOTIF-025) ; le service **refuse de démarrer** si la clé publique ne correspond pas à la privée.
- **Q-N3** : `VAPID_SUBJECT` renseigné (oui/non) ; sinon le sujet par défaut `mailto:admin@example.com` est envoyé (rejeté par certains services push, dont Apple).
- Sortie réseau vers les services push (T2) : surcouche `docker-compose.notification-egress.yml` (Manuel-infra, hors de ce plan).

## 2. GO-N1 : mesures N1–N7 (lecture seule)

Lancé par l'utilisateur, session `READ ONLY`, nombres seulement, moins de 10 s. Les requêtes (cadrage §10.2) **n'ont pas été jouées à blanc** sur une base jetable : une requête en échec arrête le script sans verdict.
```
bash /Users/macos/Sites/wt-notif-t1/docs/ops/scripts/mesures-notification-n1-n7.sh
```
Relevé et verdict : `~/taskora-backups/bascule-notification/mesures-n1-n7.txt` (à recopier dans le cadrage §10.2).

| Mesure | Résultat | Permet ou bloque |
|---|---|---|
| N4 `type_inconnu`, `carte_sans_tableau`, `carte_autre_tableau` | tous à 0 | `VERDICT_T1=OK` : GO-N3 possible. Un seul non nul : **T1 bloquée** (V-N1, V-N2) |
| N4 `sans_carte_en1` | nombre | notifications que Symfony ne sait ni marquer ni supprimer (500) ; corrigé par T1, revient au retour arrière |
| N4 `carte_corbeille`, `tableau_corbeille` | nombre | EN3 : information |
| N1, N2 | volumes, `message_max`, `max_non_lues` | information (latence du compteur) ; au-delà de 500 non lues, mesurer SC-NOTIF-023 avant |
| N3 | ex aequo de date | information (ordre différent de Symfony, R-N8) |
| N5 `hachage_faux` | 0 attendu | non nul : **T1 bloquée** (V-N3.hachage_faux : `go-notification-t1.sh` s'arrête avant la commutation ; `VERDICT_T1` ne le juge pas) |
| N5 `*_hors_motif` | 0 attendu | non nul : n'empêche pas T1, à traiter avant T2 |
| N6 `famille=autre` | 0 attendu | non nul : **bloque T2** (liste blanche) |
| N7 | reçus par type, `heure_ambigue` | T3 et D-NOTIF-OCT-1 : information |

## 3. GO-N2 : déployer l'image de T1, non routée

L'image est construite depuis `services/` du worktree du script (égal à `origin/main`) : **le checkout de production reste sur `a2b018a`**. Seul `notification` est recréé, avec le compose de production.

Avant GO-N2, mettre à jour ce worktree (la porte du script refuse si `services/` diffère d'`origin/main`) :
```
git -C /Users/macos/Sites/wt-notif-t1 fetch origin main && git -C /Users/macos/Sites/wt-notif-t1 checkout --detach origin/main
```
Puis :
```
DRY=1 bash /Users/macos/Sites/wt-notif-t1/docs/ops/scripts/go-notification-n2.sh
bash /Users/macos/Sites/wt-notif-t1/docs/ops/scripts/go-notification-n2.sh
```
Contrôles : seul `notification` change, santé, `401` sans jeton depuis `web`, journal lisible et non vide avec 0 `ERROR`, amonts inchangés. Retour automatique à `taskora-notification:avant-t1` au premier rouge ou à toute interruption du script (Ctrl-C, fermeture du terminal) ; le script annonce si ce retour est confirmé. Construction 5 à 15 min (réseau requis). Aucun effet visible. L'image embarque aussi T2 et T3, non routées (VAPID absent : aucun envoi).

**Retour arrière manuel de l'image.** L'amont d'abord : revenir à l'image de T0 alors que T1 est routée casserait les notifications (l'image de T0 n'a aucune route).
```
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set NOTIFICATION_T1_UPSTREAM=api:80 && docker tag taskora-notification:avant-t1 taskora-notification:latest && docker compose --profile notification up -d --no-deps --no-build notification
```
Si `.env` porte `NOTIFICATION_T1_UPSTREAM=notification:8080`, le remettre à `api:80`.

## 4. GO-N3 : bascule de T1 (`^/api/notifications(/.*)?$`, 5 routes)

**Prérequis** : GO-N1 `OK` ; GO-N2 fait ; répétition de T1 réussie ou dispensée ; aucune autre tranche en cours (D-NOTIF-9) ; D-NOTIF-7.
```
DRY=1 bash /Users/macos/Sites/wt-notif-t1/docs/ops/scripts/go-notification-t1.sh
bash /Users/macos/Sites/wt-notif-t1/docs/ops/scripts/go-notification-t1.sh
# essai réel (ci-dessous), puis :
bash /Users/macos/Sites/wt-notif-t1/docs/ops/scripts/check-notification.sh essai
```
- **Portes** : pré-contrôle (dont 24 h sans redémarrage de Docker, 5 Gio), amonts exacts, verdict N1–N7, répétition, image T1 en service, droit `UPDATE (is_read)`, board conforme sur la dernière heure (`check-t2.sh t5`, `verify` compris).
- **500 connus (EN1)** : seuls `POST /api/notifications/{id}/read` et `DELETE /api/notifications/{id}` en statut 500 sont exclus de la porte « 0 × 5xx », et seulement tant que Symfony sert T1 (amont `api:80` au moment du contrôle) ; le nombre exclu est affiché. Aucune exclusion après la bascule.
- **Bascule** : dump, référence `verify` de notification (V-N1, V-N2, V-N3, V-N6 à 0), sondes, une seule clé `NOTIFICATION_T1_UPSTREAM`.
- **Contrôles à chaud** (environ 1 min) : amonts et conteneurs inchangés par ailleurs, `401` sans jeton, « Ressource introuvable. » sur un chemin inconnu (preuve que notification répond), 0 × 5xx, au moins une requête au journal, 0 `ERROR` (un journal illisible est un rouge), sondes avec des réponses, `FAILED=0`, `verify` code 0. Rouge ou interruption du script : retour sur `api:80`, que ni un second Ctrl-C ni la fermeture du terminal n'interrompent.
- **Conforme** (D-SURV-ESSAI) : essai réel puis `check-notification.sh essai` vert (il exige au moins un marquage, un « Tout lire » et une suppression réussis depuis la bascule). Si seul l'essai est incomplet, il affiche `ESSAI INCOMPLET : finis l'essai et relance` (code 2, sans commande de retour) ; une vraie erreur reste `NON CONFORME` (code 1, avec la commande de retour).
- **Retour arrière** (aucun effet de données, EN1 revient) : `cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set NOTIFICATION_T1_UPSTREAM=api:80`
- **Lire une hausse de V-N4 ou V-N5** (le contrôle affiche `en hausse : compteur avant -> après` et reste NON CONFORME). Ces deux compteurs montent aussi avec l'usage normal, par des écritures que T1 ne fait pas : les notifications et les abonnements push sont encore créés par Symfony.
  - `V-N5.doublons_5s` : deux notifications identiques (même destinataire, type, texte, tableau, carte) à moins de 5 s, par exemple le même commentaire envoyé deux fois ou une carte déplacée en aller-retour. T1 ne crée aucune notification : la hausse ne vient pas de la bascule tant que `NOTIFICATION_T2_UPSTREAM` et `NOTIFICATION_T3_UPSTREAM` sont à `api:80`.
  - `V-N4.endpoint_hors_liste`, `V-N4.cles_hors_motif` : un appareil abonné pendant la fenêtre, chez un service push hors liste ou avec des clés hors motif. Sans effet sur T1 ; à traiter avant T2 (mesure N6).
  - Conduite : si seuls ces compteurs montent, que les amonts T2 et T3 sont `api:80` et que tous les autres critères sont verts, la hausse est d'usage. Après un retour automatique, relancer `go-notification-t1.sh` (il prend une nouvelle référence). Sur le contrôle « essai », le noter au compte rendu et décider avec Paul. Toute autre hausse (V-N1, V-N2, V-N3, V-N6) : retour arrière.
- **`.env` racine** (utilisateur) : `NOTIFICATION_T1_UPSTREAM=notification:8080` après la bascule, `api:80` après un retour. Aucune variable à poser avant.

### Essai réel dans l'application (environ 5 min, deux comptes)

Il faut deux comptes, A et B (on n'est jamais notifié de ses propres actions), et un tableau de recette de A.
1. Avec A, ajouter B au tableau. (B reçoit une notification « sans carte » : c'est le cas qui échoue aujourd'hui.)
2. Avec A, assigner B à une carte, puis commenter cette carte.
3. Avec B, attendre 15 secondes au plus : un chiffre apparaît sur la cloche.
4. Ouvrir la cloche : les trois notifications sont là, la plus récente en haut.
5. Cliquer sur la notification d'ajout au tableau : elle passe en « lue » et le tableau s'ouvre.
6. Rouvrir la cloche, supprimer une notification avec la croix.
7. Cliquer « Tout lire » : le chiffre disparaît.
8. Recharger la page : tout reste lu, la notification supprimée ne revient pas.
9. Onglet « Non lues » : la liste est vide.

Un message d'erreur, un chiffre qui revient ou une notification qui réapparaît : faire le retour arrière.

## 5. Suite (T2, T3) : seulement pour mémoire

T2 : clés VAPID (Q-N2), sortie réseau (surcouche egress), empreinte de clé identique, notification de test réelle, T1 conforme. T3 : voir [le plan T3](plan-deploiement-notification-T3.md).
