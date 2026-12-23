# Plan notification-service : mesures N1–N7, VAPID, bascule de T1 (lecture et marquage) et retour arrière

> **Surveillance (D-SURV-ESSAI, 23/12/2026)** : les échéances T+1 h, T+4 h et 48 h ci-dessous ne s'appliquent plus. Tranche conforme = contrôles à chaud verts, essai réel après la bascule, puis `check` complet vert. Sans essai, pas de tranche suivante.

Auteur : Manuel-ops, 16/12/2026. Statut : **plan, rien n'est lancé**. Références : [cadrage de la phase 5](../specs/phase-5-notification-cadrage.md) §7, §8, §10, [décisions D-NOTIF-8 à 10](../specs/decisions.md), [déploiement de T0 du 15/12](../reviews/2026-12-15-notification-t0-deploiement.md), [runbook board T2–T5](runbook-bascule-board-T2-T5.md) (pré-contrôle Q7, seuil, conventions). **Liste des go : [go-list.md](go-list.md).**

## 0. État constaté (16/12/2026)

- `notification` : conteneur `taskora-notification-1`, image `147b0718e9b0` (construite le 15/12 depuis `e800cc2`, T0), **`healthy`, 0 redémarrage, non routé** (`NOTIFICATION_T1..T3_UPSTREAM=api:80`), clés VAPID **vides** (push désactivé), compte et schéma `notification` créés (droits : `taskora.notification` et `push_subscription` DELETE/INSERT/SELECT, `internal_event_receipt` INSERT/SELECT).
- **Le code de T1 n'est pas fusionné** : `services/notification-service` n'a ni routes publiques, ni commande `--notification.verify` (aucun fichier `verify` dans `src/main`). L'image déployée est celle du **socle T0**. La bascule de T1 suppose donc : fusion de la tranche T1 → reconstruction de l'image → recréation de `notification` (service non routé : sans effet visible).
- `origin/main` (`b6474b0`) contient la correction `LegacyClock` (PR #53) **absente de l'image déployée** : elle sera embarquée par la reconstruction de T1.
- **Répétition RB0–RB9 de T1 : à faire après la fusion du code de T1** (pile `-p taskora-notif-rehearsal`, secrets éphémères, WireMock pour le push, `down -v` à la fin, sous verrou) ; elle ne peut pas être jouée aujourd'hui. Compte rendu attendu : `docs/reviews/<date>-notification-t1-rehearsal.md`.
- Ordre (D-NOTIF-9 = a) : bascules **après T5 de board**, intercalées avec celles d'attachment, **une seule tranche tous services confondus** dans sa fenêtre de T0 à T+4 h.

## 1. VAPID : ce que l'utilisateur fournit (T2, pas T1)

**Aucun agent ne lit `backend/.env` ni le `.env` racine.** Pour T1 (lecture et marquage, aucun appel sortant) **aucune clé VAPID n'est nécessaire**. Elles le sont avant **T2** (appareils Web Push) :
- **Q-N1** : VAPID est-il configuré en exploitation ? (`GET /api/push` d'un compte connecté renvoie `configured: true`).
- **Q-N2** : l'utilisateur place dans le `.env` racine `NOTIFICATION_VAPID_PUBLIC_KEY`, `NOTIFICATION_VAPID_PRIVATE_KEY`, `NOTIFICATION_VAPID_SUBJECT` (mêmes valeurs que `VAPID_*` de `backend/.env`, que Symfony utilise) ; puis recréation du seul service : `docker compose --profile notification up -d --no-deps notification`. Contrôle sans lire la valeur : empreinte de la clé publique renvoyée par notification-service = celle de `GET /api/push` servi par Symfony (SC-NOTIF-025) ; le service **refuse de démarrer** si la clé publique ne correspond pas à la privée.
- **Q-N3** : `VAPID_SUBJECT` renseigné (oui/non) ; sinon le sujet par défaut `mailto:admin@example.com` est envoyé (rejeté par certains services push, dont Apple).
- Sortie réseau vers les services push (T2) : surcouche `docker-compose.notification-egress.yml` (Manuel-infra, hors de ce plan).

## 2. GO-N1 : mesures N1–N7 (lecture seule, go séparé)

Requêtes : cadrage §10.2 (nombres seulement), **jouées à blanc d'abord** sur une base jetable (migrations Doctrine réelles). Accord de l'utilisateur **au moment de les lancer** (D-NOTIF-10 = a). Aucune valeur de message, de titre, d'endpoint ni de clé n'est affichée (N6 ne renvoie que des familles de services).
- **Prérequis** : pré-contrôle vert (Q7) ; aucune tranche en surveillance (la mesure est en lecture seule mais ajoute de la charge) ; `taskora` accessible.
- **Commande exacte** (une requête à la fois, session `READ ONLY` ; `source docs/ops/scripts/session.sh`)
```
dbq 'SET SESSION TRANSACTION READ ONLY; <N1 : notifications par type>'         # puis N2 à N7, textes de phase-5-notification-cadrage.md §10.2
```
| Mesure | Objet | Sert à |
|---|---|---|
| N1 | notifications par type, non lues, sans tableau/carte/acteur, `message_max` | NF4 ; EN1 (`card_id` nul = bogue de Symfony à corriger) |
| N2 | destinataires, max par destinataire, max non lues | pagination et latence du compteur |
| N3 | ex aequo de date par destinataire | ordre arbitraire de Symfony (R-N8) |
| N4 | types inconnus, carte d'un autre tableau, sans carte (EN1), carte ou tableau en corbeille (EN3) | V-N1, V-N2 |
| N5 | abonnements : comptes, jamais réussis, hachages faux, clés hors motif | V-N3, V-N4, EN6 (T2) |
| N6 | familles de services push (google, mozilla, apple, windows, autre) | liste blanche (T2) |
| N7 | reçus internes par type ; notifications de l'heure ambiguë du 25/10 (02:00 à 03:00) | idempotence (T3) ; D-NOTIF-OCT-1 |
- **Réussite** : nombres consignés (recopiés par Paul dans le cadrage) ; V-N1 = V-N2 = 0 ; N4 chiffre EN1/EN3 pour la décision D-NOTIF-7. **Arrêt** : une requête qui ne serait pas `READ ONLY`, ou qui afficherait un contenu. **Retour arrière** : sans objet. **Durée** : < 10 s au total (13 notifications connues à la mesure 2 du 07/12).

## 3. GO-N2 : déploiement de l'image de T1 (service non routé)

À faire **après** la fusion du code de T1 et sa répétition. Même modèle que T0 :
```
cd /Users/macos/Sites/TrelloScoplan && source docs/ops/scripts/session.sh
SHOW=1 bash docs/ops/scripts/precontrole.sh
dump avant-notification-t1; ids > "$D/n1-ids-avant.txt"; amonts > "$D/n1-amonts-avant.txt"
docker tag "$(docker inspect taskora-notification-1 --format '{{.Image}}')" taskora-notification:avant-t1
git fetch origin && git checkout --detach <commit de T1 fusionné>
verrou <chemin du jour>; docker compose --profile notification build notification; rmdir <chemin du verrou>
docker compose --profile notification up -d --no-deps notification
n=0; until [ "$(docker inspect -f '{{.State.Health.Status}}' taskora-notification-1)" = healthy ]; do n=$((n+2)); [ $n -gt 240 ] && break; sleep 2; done; echo "healthy après ~${n}s"
```
- **Réussite** : `ids | diff` : seule la ligne `notification` change ; `healthy` ; 0 `ERROR` ; `show` identique (`NOTIFICATION_T1..T3=api:80`) ; droits du compte inchangés (8 lignes `TABLE_PRIVILEGES`) ; schéma `taskora` inchangé. **Arrêt** : autre service touché ; pas `healthy`. **Retour arrière** : `docker tag taskora-notification:avant-t1 taskora-notification:latest && docker compose --profile notification up -d --no-deps notification` ; `git checkout --detach a2b018a`. **Durée** : build 5 à 15 min, démarrage < 1 min. Aucun effet visible (non routé).

## 4. GO-N3 : bascule de T1 (`^/api/notifications(/.*)?$`, 5 routes)

- **Prérequis** : GO-N1 conforme ; GO-N2 conforme ; T5 de board basculée **et** ses contrôles de T+4 h conformes ; **aucune** autre tranche en surveillance, y compris attachment (D-NOTIF-9) ; D-NOTIF-7 (EN1 à EN4 corrigés d'un seul côté pendant la cohabitation : **retour arrière = le bogue EN1 revient**, sans perte de données) ; répétition RB0–RB9 de T1 réussie ; e2e du panneau 🔔 verts ; pré-contrôle vert ; compte de recette (G-R).
- **Commande exacte**
```
dump avant-n1; ids > "$D/n1-ids-avant.txt"; outbox
mkdir -p -m 700 "$D/verify-notif"; chmod 777 "$D/verify-notif"
docker compose --profile notification run --rm --no-deps -T -v "$D/verify-notif:/verify" notification --notification.verify=baseline --notification.verify.baseline-file=/verify/baseline.json   # forme exacte à figer à la répétition ; T-10 min
sonde_start n1 /api/boards /api/notifications /api/notifications/unread-count /api/me /api/health
amonts | grep -c '^NOTIFICATION_T1_UPSTREAM=api:80$'        # garde : 1
date -u +%Y-%m-%dT%H:%M:%SZ                                   # T0
time docker compose exec -T web taskora-upstream set NOTIFICATION_T1_UPSTREAM=notification:8080
amonts
```
- **Contrôles à chaud (T0+1 min)** : `ids | diff` vide (`web` non recréé) ; compte de recette : panneau 🔔, marquer lue, tout marquer, supprimer ; preuve d'amont : `POST /api/notifications/{id}/read` sur une notification sans carte → **200** (EN1 corrigé ; Symfony répondrait 500) ; `--notification.verify=check` code 0 ; `outbox` inchangée ; `ERROR` = 0 ; 5xx de `web` depuis T0 = 0 ; sondes `sonde_stop; sonde_bilan n1`.
- **Surveillance** : `verify=check` à **T+1 h et T+4 h** (D-NOTIF-8), 5xx, 404 sur `/api/notifications/*` non × 2 (EN2/EN3), latence de `unread-count` (sondage), journaux R-N9 ; V-N5 sans hausse (double traitement).
- **Réussite** : commutation ≤ 5 s, 0 × 5xx, ≤ 5 sondes sans réponse par route, V-N1 à V-N6 conformes. **Arrêt** : un 5xx servi par notification, un invariant V-N en hausse, un 401/403 de service push (T2/T3 seulement) : arrêt et remontée à l'utilisateur ; retour arrière si répété.
- **Retour arrière** (aucun effet de données) : `set NOTIFICATION_T1_UPSTREAM=api:80 ; amonts ; ids | diff` ; Symfony reprend ; EN1 revient. `.env` : `NOTIFICATION_T1_UPSTREAM` réaligné (G-ENV). **Durée** : < 1 s ; surveillance 4 h.

## 5. Suite (T2, T3) : seulement pour mémoire

T2 : clés VAPID (Q-N2), sortie réseau (surcouche egress), empreinte de clé identique, notification de test réelle à T0+1 min, T1 conforme à T+1 h et T+4 h. T3 : `board` recréé avec `NOTIFICATION_INTERNAL_URL` et son secret (**une** recréation, de préférence la même que celle de `STORAGE_INTERNAL_URL` d'attachment T4), amendement autorisé du test `NginxClaimListenerStaticTest#onlyClaimIsRelayed`, adresse fixe `web:8088`. Ces go seront planifiés après T1.

## 6. Décisions proposées à Paul

1. Image de T1 déployée **non routée** avant la bascule (GO-N2), avec son propre pré-contrôle.
2. Confirmer D-NOTIF-7 : EN1 corrigé côté notification seulement tant que Symfony n'est pas corrigé (retour arrière = bogue qui revient).
3. Forme exacte de `--notification.verify` à figer à la répétition de T1 (la commande n'existe pas encore).
