# Répétition du retour arrière de T1 (RB0–RB9)

- Date : 01/12/2026, environ 10 h 15 – 10 h 37 (UTC).
- Exécution : Manuel (stack, nginx, commutations, nettoyage) et BackAli (données, `verify`, contrôles, journaux).
- Référence : `3ef3634` (= `main` après la PR #12, plus la mesure 1 de `board-facts.sql`) ; branche `rehearsal-t1`.
- Procédure : [board-migration.md](../architecture/board-migration.md) §6.2 et §7 ; [ordre de travail T0–T1](../specs/phase-3-board-workorder-t0-t1.md) §8.
- État initial : mesure 1 de `board-facts.sql` (U11), tous les invariants à 0.
- Ce rapport ne contient que des nombres et des statuts : aucun secret, jeton, mot de passe, valeur de `.env` ni e-mail.

## 1. Verdict : **ÉCHOUÉE** (RB8, critère L5)

RB0 à RB7 et RB9 sont conformes. Le mécanisme de retour arrière de T1 est démontré :
- deux bascules et un retour arrière, avec une commutation de T1 en 1,9 à 2,1 s ;
- `verify` vert en RB1, en RB6 et après RB7 ;
- outbox à `PENDING = 0` et `FAILED = 0` ;
- e2e `@board` 18/18 à chacun des trois passages ;
- claim refusé en 401 avec `INTERNAL_API_SECRET` ;
- invités inscrits avec le claim servi par Symfony puis par board-service.

**RB8 n'est pas conforme à la lettre** :
- **156 réponses 502** sur `GET /api/me`. Elles sont dues à la recréation d'identity, imposée par la commutation de `INVITATION_CLAIM_URL` et `INVITATION_CLAIM_SECRET` : environ 7 s sans identity à chaque commutation. Or L5 exige « 0 × 5xx pendant les répétitions ». Aucune 5xx n'est venue des routes T1 ni de board-service.
- **7 lignes `INFO` contenant un e-mail** dans les journaux de Symfony (`api`). Ce comportement existait déjà et ne vient pas de board-service. Les journaux de board, web et identity sont propres.

Aucun code applicatif n'a été modifié. Écarts détaillés au §5.

## 2. Environnement

| Élément | Valeur |
|---|---|
| Hôte | Apple Silicon, 8 CPU, Docker 27.3.1, Compose 2.29.7, images `arm64` |
| Projet | `docker compose -p taskora-rehearsal --env-file <fichier vide> -f docker-compose.yml --profile identity --profile board` (database, api, converter, db-init, identity, board, web) |
| Ports (127.0.0.1, libres et vérifiés avant) | web 38080, api 38081, database 33307. board et identity ne sont pas publiés : l'overlay `-dev` n'est pas utilisé. |
| Images | construites depuis `3ef3634` : `taskora-rehearsal-{api,web,identity,board}` ; supprimées en RB9 |
| Secrets | 9 valeurs `openssl rand -hex 32`, toutes distinctes (U12 : `INTERNAL_API_SECRET`, `INTERNAL_SECRET_IDENTITY_TO_BOARD` et `INTERNAL_SECRET_BOARD_TO_SYMFONY` distincts). Fichier hors dépôt en mode 600, jamais affiché, supprimé en RB9. Le worktree n'a ni `.env` ni `backend/.env`. |
| Réglages | `IDENTITY_UPSTREAM=identity:8080` (état d'après la phase 1), `BOARD_ROUTING_MARKER=on`, T2–T5 sur `api:80` |
| Commutation | `BOARD_T1_UPSTREAM`, `INVITATION_CLAIM_URL` et `INVITATION_CLAIM_SECRET` changés ensemble, puis `up -d --no-deps --no-build web identity`. Avant chaque commutation, les journaux de web et d'identity sont exportés (N2 de la phase 1). |
| Contrôle de chaque commutation | Environnement de web ; gabarit nginx rendu (nombre de `board:8080`) ; `INVITATION_CLAIM_URL` d'identity ; égalité de `INVITATION_CLAIM_SECRET` avec le bon secret, comparée par empreintes SHA-256 calculées dans les conteneurs. Aucune valeur n'est affichée. |
| Mesure | sondes à 10 requêtes/s pendant chaque commutation : `GET /api/boards` (T1, marqueur `X-Taskora-Backend`) et `GET /api/me` (identity) |
| `verify` | `run --rm --no-deps -T board --board.verify=baseline\|check --board.verify.baseline-file=<répertoire monté hors dépôt>` |
| e2e | Playwright 1.65.1 (`mcr.microsoft.com/playwright:v1.65.1-noble`), dépendances installées par `npm ci` dans `node:24-alpine` (volume npm temporaire), `--grep @board`, `CI=true`, `E2E_BOARD_BACKEND=board\|symfony` |

## 3. Tableau RB0–RB9

| # | Attendu (T1) | Obtenu | Verdict |
|---|---|---|---|
| RB0 | Stack neuve et saine ; jeu de référence | Stack saine en 61 s (healthchecks api, board, identity ; `db-init` exit 0). Données par l'API, T1 servie par Symfony (marqueur absent sur 100 % des appels T1) : 4 comptes, 4 tableaux, 8 adhésions, 5 invitations, 13 listes, 4 cartes, 1 fichier Trello en attente, 5 notifications. Détail au §4. | ✅ |
| RB1 | `verify=baseline` consigné | exit 0 ; 12 compteurs, tous à 0 (§6) | ✅ |
| RB2 | Bascule T1 et claim ; routage conforme ; T2–T5 sur Symfony | Commande 1,9 s ; T1 servie par board **2,1 s** après le début ; 0 réponse de l'ancien amont ensuite ; claim : URL board et secret identity → board. Table de routage 12/12 : 4 T1 marquées, 4 T2, `trello-files`, `notifications`, `health` et `/api/me` non marquées. | ✅ |
| RB3 | Écritures T1 via board et inscription d'un invité via identity ; claim de board refusé (401) avec `INTERNAL_API_SECRET` ; e2e verts | API : 18/18 (création, membres, rôle, retrait, invitation puis annulation, favori, renommage, corbeille, restauration). 2 invités inscrits par identity (claim board), dont un invité en RB0 par Symfony. Claim de board : **401** avec `INTERNAL_API_SECRET`, 401 avec `INTERNAL_SECRET_BOARD_TO_SYMFONY`, 401 sans secret. e2e **18/18**. | ✅ |
| RB4 | Retour arrière ; commutation ≤ 5 s ; outbox `PENDING = 0`, `FAILED = 0` | Commande 1,8 s ; T1 servie par Symfony **2,0 s** après le début ; routage 12/12. Outbox board : 0 `PENDING`, 0 `FAILED` dès la commutation (24 `DELIVERED`). Identity : 33 claims de rattrapage `PENDING` → **0 en 36 s**, 0 `FAILED`. `--board.outbox-drain` : `outbox.processed=0`. | ✅ |
| RB5 | Via Symfony : lecture et écriture des tableaux de RB3 (carte n° 1 dans un tableau neuf) ; inscription d'un invité (claim Symfony) | 14/14 : RB3 relu (renommage, favori, restauration) ; carte créée dans E (créé par board) → **numéro 1** ; description, membre, rôle, corbeille, restauration, favori, invitation. Invité inscrit : adhésion à A **et** à C (dans la corbeille). e2e via Symfony **18/18**. | ✅ |
| RB6 | `verify=check` vert, aucun écart nouveau | exit 0, `verify.regressed=0`, 12 compteurs à 0 | ✅ |
| RB7 | Re-bascule, e2e verts, lecture des écritures de RB5 | Commande 1,8 s ; T1 sur board en **1,9 s** ; routage 12/12. Écritures de RB5 relues via board : 9/9 (description, rôle admin, membre réajouté, 1 carte, favori retiré, invitation). 2 invités inscrits (claim board) sur des invitations créées par Symfony. e2e **18/18**. `verify=check` : exit 0, `regressed=0`. | ✅ |
| RB8 | 0 jeton, secret ou e-mail en `INFO` ; 0 × 5xx (L5) | 0 secret, 0 jeton, 0 mot de passe de recette, 0 `Bearer`, 0 champ `password`. E-mails en `INFO` : board 0, web 0, identity 0, **api 7**. 5xx : routes T1 et board 0, **`GET /api/me` 156 × 502** pendant les recréations d'identity. | ❌ |
| RB9 | Aucune ressource `taskora-rehearsal` | `down -v --remove-orphans` ; 4 images et le volume npm supprimés ; fichier de secrets et répertoire de travail supprimés. 0 conteneur, 0 volume, 0 réseau, 0 image `taskora-rehearsal`. Les autres conteneurs de la machine ont les mêmes id, état et `StartedAt` qu'avant. | ✅ |

## 4. Détails chiffrés

### 4.1 Jeu de référence (RB0)
| Élément | Nombre |
|---|---|
| Comptes (inscrits via identity, projetés dans `taskora.user`) | 4 : propriétaire, administrateur, membre, non-membre |
| Tableaux | 4 : A et B (propriétaire), C (autre propriétaire, **dans la corbeille**), D (import Trello) |
| Adhésions par rôle | owner 4, admin 1, member 3 |
| Invitations | 5, dont 1 sur C (corbeille) ; un même e-mail est invité sur A et sur C |
| Listes | 13 : 11 ouvertes, 1 archivée, 1 dans la corbeille |
| Cartes | 4 |
| Fichiers Trello en attente (`trello_import_file`) | 1 (export synthétique, aucun transfert) |
| Notifications | 5 |
| Outbox board | 0 |

Fin de répétition, comptes e2e compris : 108 comptes (identity 108), 81 tableaux dont 13 dans la corbeille, 132 adhésions, 7 invitations en attente, 5 cartes.

### 4.2 Commutations (sondes à 10 requêtes/s)
| Commutation | Commande `up -d web identity` | T1 sur le nouvel amont | T1 sans réponse (fermeture, aucune 5xx) | Indisponibilité d'identity (`/api/me`) |
|---|---|---|---|---|
| RB2 → board | 1,9 s | 2,1 s | 1,7 s (17 sondes) | 7,0 s : 17 sans réponse + **50 × 502** |
| RB4 → Symfony | 1,8 s | 2,0 s | 1,5 s (15 sondes) | 7,6 s : 14 sans réponse + **57 × 502** |
| RB7 → board | 1,8 s | 1,9 s | 1,5 s (15 sondes) | 6,9 s : 15 sans réponse + **49 × 502** |

Après chaque commutation, aucune réponse T1 n'est venue de l'ancien amont. Le gabarit rendu contenait `board:8080` 1 fois après une bascule et 0 fois après le retour arrière.

### 4.3 Outbox
| Moment | board (Symfony) | identity (claims) |
|---|---|---|
| Avant RB4 | 24 `DELIVERED`, 0 `PENDING`, 0 `FAILED` | 45 `DELIVERED`, 33 `PENDING` (rattrapages à +60 s) |
| RB4, après vidage | 24 `DELIVERED`, **0 `PENDING`, 0 `FAILED`** ; 61 `HELD` (`broker`, attendu) | 78 `DELIVERED`, **0 `PENDING`** (36 s), 0 `FAILED` |
| Après RB7, après vidage | 44 `DELIVERED`, 0 `PENDING`, 0 `FAILED` ; 114 `HELD` | 216 `DELIVERED`, 0 `PENDING` (43 s), 0 `FAILED` |

`last_error` non nul dans l'outbox de board : 0.

### 4.4 Claim croisé
| Appel | Statut |
|---|---|
| `POST board:8080/internal/invitations/claim` avec `INTERNAL_API_SECRET` (réseau interne, depuis `api`) | **401** |
| idem avec `INTERNAL_SECRET_BOARD_TO_SYMFONY` | 401 |
| idem sans secret | 401 |
| `/internal/invitations/claim` et `/api/internal/invitations/claim` via nginx | 405 (fichier statique) / 404 : non routés |
| Inscriptions d'invités, claim servi par board (RB3, RB7) | 4/4 adhésions visibles dès la première lecture |
| Inscription d'un invité, claim servi par Symfony (RB5) | 1/1 ; 2 adhésions (A, et C dans la corbeille) |

## 5. Écarts

### Bloquant (critère L5 de RB8)
- **B1 : 502 sur les routes d'identity à chaque commutation de T1.**
  - Étape : RB2, RB4 et RB7, constaté en RB8.
  - Attendu : 0 × 5xx pendant la répétition (L5).
  - Obtenu : 156 × 502 sur `GET /api/me` (50, 57, 49), plus des connexions sans réponse. Identity est indisponible 6,9 à 7,6 s à chaque commutation. Login, inscription et `/api/me` sont touchés pour tous les utilisateurs, pas seulement pour T1.
  - Hypothèse : `INVITATION_CLAIM_URL` et `INVITATION_CLAIM_SECRET` ne se changent qu'en **recréant** identity (board-migration.md §5.3, U12). Pendant le démarrage de la JVM, nginx répond 502 (`connect() failed (111)`). La recréation de web, seule, ne produit aucune 5xx.
  - Renvoi à **Manuel** et **BackAli**, sans correction pendant la répétition. Pistes :
    - démarrer une seconde instance d'identity saine avant de retirer l'ancienne ;
    - rendre l'URL et le secret du claim relisibles sans redémarrage ;
    - découpler la commutation d'identity de celle de web. Les deux implémentations du claim sont équivalentes et idempotentes ; il reste à vérifier que la fenêtre de coupure est alors annoncée ou absente.
  - Sinon, **Paul** décide si L5 s'applique à cette coupure annoncée.

### Non bloquants
- **N1 : e-mails en `INFO` dans les journaux de Symfony (`api`).** 7 lignes du canal `security` (« Authenticator successful », jeton `JWTPostAuthenticationToken(user=<e-mail>)`).
  - Elles sont vidées par le gestionnaire `fingers_crossed` de prod à chaque « Uncaught PHP Exception » (8, toutes des 4xx attendues : 400 et 409 des e2e).
  - Ce comportement existait avant la migration et ne relève pas de board-service : SC-BOARD-026 (board et nginx) est conforme, avec 0 occurrence.
  - Le texte de RB8 inclut pourtant `api`. Renvoi à BackAli, qui peut exclure le canal `security` du tampon, ajouter 400 et 409 à `excluded_http_codes`, ou journaliser l'id utilisateur. Paul décide si le point bloque T1.
- **N2 : micro-coupure de T1 à chaque recréation de web.** 1,5 à 1,7 s sans réponse, aucune 5xx, commutation ≤ 5 s respectée. Même constat qu'en phase 1 (N1).
- **N3 : `verify` et `outbox-drain` démarrent Flyway.** Ils valident le schéma `board` et le migreraient si une migration était en attente. Aucune écriture constatée (schéma à jour, version 2). À noter pour l'exigence « lecture seule » du §8.
- **N4 : nom de destination trompeur.** La destination de l'outbox d'identity reste `symfony-invitations` alors que le claim est servi par board après la bascule. Ce n'est qu'un libellé, mais il peut induire en erreur la surveillance (§9).

### Écarts au plan (assumés)
1. **Comptes.** Les comptes sont inscrits **via identity**, l'amont d'authentification après la phase 1, et projetés dans `taskora.user`. Les données de tableaux sont créées par l'API Symfony (T1 sur `api:80` en RB0). Aucune copie de `taskora`.
2. **Tableaux.** Un 4ᵉ tableau (D, import Trello synthétique) sert à obtenir un fichier Trello en attente. RB3 crée en plus E et G.
3. **e2e.** Les e2e sont joués aussi en RB5 contre Symfony, en plus de RB3 et RB7.
4. **Test du 401.** Il passe par le réseau interne, depuis le conteneur `api`, et non par un port publié de board.

## 6. `verify` (nombres)
| Compteur | Baseline (RB1) | Check RB6 | Check après RB7 |
|---|---|---|---|
| V1.open_card_positions | 0 | 0 | 0 |
| V2.closed_card_positions | 0 | 0 | 0 |
| V3.card_seq_behind | 0 | 0 | 0 |
| V3.duplicate_numbers | 0 | 0 | 0 |
| V4.owner | 0 | 0 | 0 |
| V5.assignee_not_member | 0 | 0 | 0 |
| V6.cover_other_board | 0 | 0 | 0 |
| V6.field_value_other_board | 0 | 0 | 0 |
| V6.label_other_board | 0 | 0 | 0 |
| V7.card_list_board | 0 | 0 | 0 |
| V8.outbox_failed | 0 | 0 | 0 |
| V8.outbox_pending_stale | 0 | 0 | 0 |
| `verify.regressed` | — | 0 | 0 |
| Code de sortie | 0 | 0 | 0 |

## 7. e2e `@board`
| Passage | Amont T1 | Réussis / total | Échecs | Ignorés | Durée |
|---|---|---|---|---|---|
| RB3 | board-service | **18 / 18** | 0 | 0 | 43,9 s |
| RB5 | Symfony | **18 / 18** | 0 | 0 | 40,1 s |
| RB7 | board-service | **18 / 18** | 0 | 0 | 40,6 s |

Fuite dans les rapports et les sorties Playwright : 0 secret, 0 jeton.

## 8. Journaux (RB8)
Ont été analysés en mémoire les journaux exportés avant chaque recréation, plus ceux des conteneurs finaux. Les nombres de lignes sont lus sur ces exports.

| Service | Lignes | Secret | Jeton JWT | Mot de passe de recette | `Bearer` | E-mail en `INFO` | 5xx | ERROR |
|---|---|---|---|---|---|---|---|---|
| board | 32 | 0 | 0 | 0 | 0 | **0** | 0 | 0 |
| web (4 conteneurs) | 2 470 | 0 | 0 | 0 | 0 | 0 | **156** (502, toutes sur `GET /api/me`) | — |
| identity | 160 | 0 | 0 | 0 | 0 | 0 | — | 0 |
| api | 272 | 0 | 0 | 0 | 0 | **7** (N1) | — | 7 (4xx « Uncaught », N4 de la phase 1) |

Client de recette, sondes comprises :
- RB0 : 30 appels ; RB3 : 22 ; RB5 : 13, aucune 5xx.
- RB2 : 50 × 502 ; RB4 : 57 × 502 ; RB7 : 49 × 502, toutes sur les sondes `/api/me` pendant la recréation d'identity.

## 9. Suites
1. **Manuel et BackAli** : traiter B1 (commutation d'identity sans coupure), puis rejouer au minimum RB2, RB4, RB7 et RB8 sur une stack `taskora-rehearsal` neuve.
2. **BackAli** : N1 (journaux de sécurité de Symfony) et N3 (Flyway dans les commandes).
3. **Paul** : décider si N1 bloque la sortie de T1 et si L5 couvre une coupure d'identity annoncée.
