# Répétition du retour arrière de T1 (RB0–RB9), 2ᵉ passage après U14

- Date : 01/12/2026, environ 12 h 05 – 12 h 25 (UTC).
- Exécution : Manuel (stack, commutations, nettoyage) et BackAli (données, `verify`, contrôles, journaux).
- Référence : `a54ad3d` = `a309603` (lot U14 complet, revue acceptée) + corrections m4 et m5.
- Procédure : [board-migration.md](../architecture/board-migration.md) §6 et §7 ; [ordre de travail T0–T1](../specs/phase-3-board-workorder-t0-t1.md) §8 et §14 (attendus A6, A7).
- Comparaison : [1ʳᵉ répétition](2026-12-01-board-t1-rollback-rehearsal.md).
- Ce rapport ne contient que des nombres et des statuts : aucun secret, jeton, mot de passe, valeur de `.env` ni e-mail.

## 1. Verdict : **ÉCHOUÉE à la lettre sur un seul seuil (RB2, N2)** ; B1 est résolu

- **B1 est résolu.** Sur les 3 commutations, aucune 5xx, ni sur `/api/me` (50, 57 et 49 × 502 à la 1ʳᵉ répétition), ni sur les routes T1, ni sur `/api/health`, ni sur le claim par `web:8088`.
- **identity n'a pas bougé** : même `Id`, même `StartedAt` et `RestartCount` = 0, de RB0 jusqu'à juste avant RB9.
- Les autres attendus d'U14 sont tenus en RB2, RB4 et RB7 :
  - commutation ≤ 5 s ;
  - gabarit rendu à 2/0/2 occurrences de `board:8080` ;
  - routage 12/12 ;
  - outbox de board et d'identity à 0 `FAILED` et 0 `PENDING`.
- Le reste de la répétition est conforme : `verify` vert ×3, e2e `@board` 18/18 ×3, et les claims refusés en 401.
- **Seul écart, E1** : en **RB2**, la micro-coupure de `web` dure **3,0 s** (29 sondes sans réponse par route), au-delà du seuil A7 (≤ 2,0 s, ≤ 20 sondes). Elle ne produit aucune 5xx. RB4 et RB7 restent sous le seuil (1,0 s et 1,8 s), tout comme une mesure complémentaire hors procédure (1,1 s). Voir le §5.

Aucun code applicatif n'a été modifié. Aucun script compose ni nginx de la stack n'a été modifié.

## 2. Environnement

| Élément | Valeur |
|---|---|
| Hôte | Apple Silicon, 8 CPU, Docker 27.3.1, Compose 2.29.7. Charge moyenne sur 1 min relevée à chaque commutation : 6,6 à 9,4 (RB2) ; 6,8 (RB4) ; **63,3** (RB7) ; 5,9 (mesure complémentaire) |
| Projet | `docker compose -p taskora-rehearsal --env-file <fichier vide> -f docker-compose.yml --profile identity --profile board` (database, api, converter, db-init, identity, board, web) |
| Ports (127.0.0.1, vérifiés libres avant) | web 38080, api 38081, database 33307. 8088, board et identity ne sont pas publiés (overlay `-dev` non utilisé) |
| Images | `taskora-rehearsal-{api,web,identity,board}` construites depuis `a54ad3d`, supprimées en RB9 |
| Secrets | 9 valeurs `openssl rand -hex 32`, toutes distinctes. Fichier hors dépôt en mode 600, jamais affiché, supprimé en RB9. Aucun `.env` présent ni lu |
| Réglages | `IDENTITY_UPSTREAM=identity:8080`, `BOARD_ROUTING_MARKER=on`, T2–T5 sur `api:80`. `INVITATION_CLAIM_*` non définies : défauts compose A4 |
| Ordre de démarrage (§14.2) | `api` (database comprise), sain en 12 s ; puis `web` ; puis `db-init`, identity et board, sains à 25 s ; puis converter |
| Commutation | `BOARD_T1_UPSTREAM` seul, puis `up -d --no-deps --no-build web`. Journal de `web` exporté avant chaque recréation |
| Mesure (même méthode qu'à la 1ʳᵉ) | Sondes à 10 requêtes/s, de 3 s avant la commande jusqu'à 15 s après : `GET /api/boards` (T1, marqueur), `GET /api/me` (identity), `GET /api/health` (Symfony, hors T1). En plus (§14.2) : `POST http://web:8088/internal/invitations/claim` depuis le conteneur `api`, avec le secret d'identity lu dans l'environnement du conteneur et un `userId` inconnu, environ 10 par seconde |
| `verify` | `run --rm --no-deps -T board --board.verify=baseline\|check --board.verify.baseline-file=<répertoire monté hors dépôt>` |
| e2e | Playwright 1.65.1 (`mcr.microsoft.com/playwright:v1.65.1-noble`) sur le réseau de la stack (`E2E_BASE_URL=http://web`), dépendances `npm ci` dans `node:24-alpine` (volume temporaire), `--grep @board --project=chromium`, `CI=true`, `E2E_BOARD_BACKEND=board\|symfony` |

## 3. Tableau RB0–RB9

| # | Attendu (T1, U14) | Obtenu | Verdict |
|---|---|---|---|
| RB0 | Stack neuve et saine ; jeu de référence ; ordre `api` → `web` → identity | Stack saine en 25 s ; `db-init` exit 0. Contrôles avant la bascule : `INVITATION_CLAIM_URL` d'identity = `http://web:8088`. Empreinte du secret d'identity = celle de `INTERNAL_SECRET_IDENTITY_TO_BOARD` (api, board), ≠ celle de `INTERNAL_API_SECRET`. Gabarit : 0 × `board:8080`. Données : 28/28 appels conformes, marqueur absent 28/28. 1 invité inscrit (claim par `web:8088` → Symfony), adhésion visible. Détail au §4.1 | ✅ |
| RB1 | `verify=baseline` consigné | exit 0 ; 12 compteurs à 0 ; Flyway : « validated 2 migrations », aucune migration | ✅ |
| RB2 | Routage conforme ; T2–T5 sur Symfony ; gabarit 2 × `board:8080` ; claim servi par board ; identity inchangé ; commutation ≤ 5 s ; coupure ≤ 2,0 s ; 0 × 5xx | Commande 4,10 s ; T1 servie par board **4,36 s** après le début (≤ 5 s) ; 0 réponse de l'ancien amont ensuite. Routage 12/12 (4 T1 marquées). Gabarit **2**. Claim `web:8088` : 132 × 404 `Utilisateur introuvable.`, 7 sans réponse, **0 × 5xx**. identity : même `Id` et même `StartedAt`, `RestartCount` = 0. **0 × 5xx** sur toutes les sondes. Coupure : **3,0 s, 29 sondes par route** (seuil : 2,0 s, 20 sondes) | ❌ (E1, N2 seulement) |
| RB3 | Écritures T1 via board ; invités inscrits via identity (claim board) ; claim de board refusé (401) avec `INTERNAL_API_SECRET`, en direct et par `web:8088` ; e2e verts | API : 26/26 conformes, marqueur 20/20. 3 invités inscrits (claim board) : adhésions 3/3 dès la première lecture. 401 : 3/3 en direct, 2/2 par `web:8088`. e2e **18/18** | ✅ |
| RB4 | Retour arrière (`web` seul) ≤ 5 s ; outbox board 0 `PENDING` et 0 `FAILED` ; outbox identity 0 `FAILED` et 0 `PENDING` ≤ 120 s ; gabarit 0 ; identity inchangé ; 0 × 5xx | Commande 1,16 s ; T1 servie par Symfony **1,40 s** après le début ; routage 12/12. Gabarit **0**. Coupure 1,0 s (10 sondes). **0 × 5xx**. identity : même `Id` et `StartedAt`, `RestartCount` = 0. Outbox board : 0 `PENDING`, 0 `FAILED`. Outbox identity : 33 `PENDING` avant la commutation → **0 à +47 s** (premier relevé), 0 `FAILED`. `--board.outbox-drain` : exit 0, `outbox.processed=0` | ✅ |
| RB5 | Via Symfony : lecture et écriture des tableaux de RB3 (carte n° 1 dans un tableau neuf) ; invité inscrit (claim Symfony) | 18/18 conformes, marqueur absent 11/11. Écritures de RB3 relues 3/3 (renommage et favori de E, G restauré, description de A). Carte créée dans E (créé par board) → **numéro 1**. Invité inscrit : 2 adhésions (A, **et** C dans la corbeille). e2e via Symfony **18/18** | ✅ |
| RB6 | `verify=check` vert | exit 0, `verify.regressed=0`, 12 compteurs à 0 | ✅ |
| RB7 | Re-bascule (comme RB2), e2e, lecture des écritures de RB5 | Contrôles préalables : URL fixe et égalité des empreintes, conformes. Commande 2,01 s ; T1 sur board en **2,19 s** ; routage 12/12. Gabarit **2**. Coupure 1,8 s (16 sondes). **0 × 5xx**. Claim `web:8088` : 196 × 404, 6 sans réponse, 0 × 5xx. identity inchangé. Écritures de RB5 relues via board : 8/8 (voir l'écart de méthode 5 au §5). 2 invités (invitations créées par Symfony) inscrits avec le claim board : 2/2. 401 en direct : 2/2. e2e **18/18**. `verify=check` : exit 0, `regressed=0` | ✅ |
| RB8 | 0 jeton, secret ou e-mail en `INFO` ; 0 × 5xx (L5), `/api/me` compris ; `StartedAt` d'identity identique | 0 secret, 0 JWT, 0 mot de passe de recette, 0 `Bearer`, 0 champ `password` dans les 4 services. E-mails en `INFO` : board 0, web 0, identity 0, **api 7** (N1, préexistant). **5xx : 0** dans les journaux de `web` (écoutes 80 et 8088), dont 0 sur `/api/me` et 0 par l'amont board. identity : `Id`, `StartedAt` et `RestartCount` = 0 identiques à la référence de RB0 | ✅ (N1 à part) |
| RB9 | Aucune ressource `taskora-rehearsal` | `down -v --remove-orphans --rmi local` ; volume e2e supprimé ; fichier de secrets et répertoire de travail supprimés. 0 conteneur, 0 volume, 0 réseau, 0 image `taskora-rehearsal`. Les 33 autres conteneurs de la machine (`taskora`, `taskora-ci-board`, scoplan-*, traefik, ubix, tef-prep) ont les mêmes `Id`, état, `StartedAt` et `RestartCount` avant et après | ✅ |

## 4. Détails chiffrés

### 4.1 Jeu de référence (RB0, T1 sur Symfony)
| Élément | Nombre |
|---|---|
| Comptes inscrits via identity et projetés dans `taskora.user` | 5 : propriétaire, administrateur, membre, non-membre, plus 1 invité (inscrit en RB0) |
| Tableaux | 4 : A et B (propriétaire), C (administrateur, **dans la corbeille**), D (import Trello) |
| Adhésions par rôle | owner 4, admin 1, member 4 (dont l'invité de RB0) |
| Invitations | 5 créées, dont 1 sur C (corbeille) et 1 même e-mail sur A et C ; 4 en attente après l'inscription de RB0 |
| Listes | 14 : 11 ouvertes, 2 archivées, 1 dans la corbeille |
| Cartes | 4 (3 dans A, 1 importée dans D) |
| Fichiers Trello en attente | 1 (export synthétique, aucun transfert) |
| Notifications | 6 |
| Outbox board | 0 |

Fin de répétition, comptes e2e compris : 110 comptes (identity 110), 81 tableaux dont 13 dans la corbeille, adhésions owner 81, admin 18, member 35, 6 invitations en attente, 5 cartes.

### 4.2 Commutations : comparaison avec la 1ʳᵉ répétition

| Commutation | Commande (1ʳᵉ → 2ᵉ) | T1 servie par le nouvel amont | Sondes T1 sans réponse (coupure) | 5xx `/api/me` | 5xx T1 `/api/boards` | 5xx `/api/health` | Claim `web:8088` : 5xx et sans réponse | identity |
|---|---|---|---|---|---|---|---|---|
| RB2 → board | 1,9 → **4,10 s** | 2,1 → **4,36 s** | 17 (1,7 s) → **29 (3,0 s)** | 50 → **0** | 0 → **0** | — → 0 | 0 × 5xx / 7 sur 139 | recréé → **inchangé** |
| RB4 → Symfony | 1,8 → **1,16 s** | 2,0 → **1,40 s** | 15 (1,5 s) → **10 (1,0 s)** | 57 → **0** | 0 → **0** | — → 0 | 0 × 5xx / 1 sur 194 | recréé → **inchangé** |
| RB7 → board | 1,8 → **2,01 s** | 1,9 → **2,19 s** | 15 (1,5 s) → **16 (1,8 s)** | 49 → **0** | 0 → **0** | — → 0 | 0 × 5xx / 6 sur 202 | recréé → **inchangé** |
| Total | | | | **156 → 0** | 0 → 0 | 0 | 0 × 5xx | |
| Mesure complémentaire, hors procédure (`--force-recreate web`, amont inchangé) | 1,16 s | — | 10 (1,1 s) | 0 | 0 | 0 | 0 × 5xx / 3 sur 213 | inchangé |

Pour chaque commutation, environ 183 à 213 sondes par route. La fenêtre sans réponse est la même pour les trois routes de `web` (N2 touche tout `web`). L'indisponibilité propre à identity (6,9 à 7,6 s à la 1ʳᵉ répétition) a disparu.

### 4.3 identity (`docker inspect`)
| Relevé | `Id` (12 premiers caractères) | `State.StartedAt` | `RestartCount` |
|---|---|---|---|
| Référence, après le démarrage (RB0) | `9b53a70afa7a` | 2026-12-01T12:08:28.617Z | 0 |
| Après RB2, RB4 et RB7, et après la mesure complémentaire | identique | identique | 0 |
| Avant RB9 | identique | identique | 0 |

### 4.4 Outbox
| Moment | board (Symfony) | identity (claims `symfony-invitations`) |
|---|---|---|
| Avant RB4 | 25 `DELIVERED`, 0 `PENDING`, 0 `FAILED` ; 64 `HELD` (`broker`, attendu) | 49 `DELIVERED`, 33 `PENDING` (rattrapages à +60 s), 0 `FAILED` |
| RB4, premier relevé (+47 s) | 25 `DELIVERED`, **0 `PENDING`, 0 `FAILED`** ; 64 `HELD` | 82 `DELIVERED`, **0 `PENDING`, 0 `FAILED`** |
| Après RB7, e2e comprises (+136 s) | 45 `DELIVERED`, **0 `PENDING`, 0 `FAILED`** ; 117 `HELD` | 220 `DELIVERED`, **0 `PENDING`, 0 `FAILED`** |

- `last_error` non nul : board 0, identity 0.
- Retard maximal entre l'échéance (`available_at`) et la livraison d'un claim, sur toute la répétition : **5 s**.
- Le relevé à +136 s de RB7 a été pris après les e2e, qui inscrivent des invités après la commutation. Les claims `PENDING` à ce moment sont les rattrapages à +60 s de ces inscriptions : aucun n'a attendu plus de 5 s après son échéance.

### 4.5 Claim croisé (RB3, RB7)
| Appel (depuis le conteneur `api`, réseau interne) | Statut |
|---|---|
| `board:8080/internal/invitations/claim` avec `INTERNAL_API_SECRET` | **401** (RB3 et RB7) |
| idem avec `INTERNAL_SECRET_BOARD_TO_SYMFONY` | 401 (RB3 et RB7) |
| idem sans secret | 401 |
| `web:8088/internal/invitations/claim` avec `INTERNAL_API_SECRET`, T1 sur board | **401** |
| idem avec `INTERNAL_SECRET_BOARD_TO_SYMFONY` | 401 |
| idem avec le secret d'identity et un `userId` inconnu | 404 `Utilisateur introuvable.` |
| `web:8088/internal/notifications` | 404 (non relayé) |
| Écoute publique (38080) : `POST /internal/invitations/claim` et `POST /api/internal/invitations/claim` | 404 et 404 |

| Inscriptions d'invités | Claim servi par | Adhésions visibles dès la première lecture |
|---|---|---|
| RB0 (1 invité) | Symfony | 1/1 |
| RB3 (3 invités) | board | 3/3 |
| RB5 (1 invité, invité sur A et sur C dans la corbeille) | Symfony | 2/2 |
| RB7 (2 invités, invitations créées par Symfony) | board | 2/2 |

Journal de l'écoute 8088, avant la mesure complémentaire : 668 lignes.
- Vers board (`:8080`) : 138 × 200, 4 × 401 et 278 × 404.
- Vers Symfony (`:80`) : 82 × 200 et 165 × 404.
- 2 × 404 locaux (`/internal/notifications`).
- 0 × 5xx.

## 5. Écarts

### E1 : coupure de `web` au-delà du seuil N2 en RB2 (non bloquant à mon avis ; décision de Paul)
- Étape : RB2.
- Attendu (A7) : ≤ 2,0 s sans réponse, soit ≤ 20 sondes, et 0 × 5xx.
- Obtenu : 3,0 s, soit 29 sondes sans réponse sur chacune des 3 routes de `web`, et **0 × 5xx**. La commande de recréation a pris 4,10 s, contre 1,16 à 2,01 s pour les autres. La commutation, à 4,36 s, reste ≤ 5 s.
- Comparaison : 1,0 s en RB4, 1,8 s en RB7 (sous une charge de 63), 1,1 s pour la mesure complémentaire. À la 1ʳᵉ répétition : 1,5 à 1,7 s.
- Hypothèse : la durée de la commande `docker compose` (arrêt et recréation du conteneur, sur un hôte chargé à 6,6–9,4) allonge la fenêtre. Ce n'est ni un défaut d'identity ni un défaut de board : aucune 5xx, et le claim n'a perdu que 7 sondes, rejouables.
- Suite proposée : Paul décide si A7 tolère cet écart ponctuel. Sinon, Manuel avance le lot « rechargement sans recréation » (N2, avant T2), puis on rejoue RB2.

### Écarts de méthode (assumés, sans effet sur les verdicts)
1. **Invité en RB0.** Un invité est inscrit dès RB0 (claim Symfony par `web:8088`) pour vérifier l'adresse fixe avant la première bascule.
2. **Tableaux.** RB3 crée E et G ; RB5 y écrit.
3. **e2e.** Les e2e sont joués aussi en RB5 contre Symfony. Ils passent par le réseau de la stack (`http://web`) et non par le port publié.
4. **Mesure complémentaire.** Une recréation forcée de `web`, avec le même amont, est faite après RB7 pour qualifier E1. Elle ne change pas le routage, et ses sondes sont comprises dans RB8 : 0 × 5xx.
5. **Comptage de la carte en RB7.** Le script de recette lisait le nombre de cartes de E sur `GET /api/boards/{id}/cards` (T2, Symfony). Cette route renvoie un objet vide sans paramètre de liste : c'est une erreur du script, pas de l'application. La carte a été relue via board, par le total de la liste dans `GET /api/boards/{id}` : 1. La base confirme 1 carte, de numéro 1. L'écart est compté conforme.
6. **Délai de l'outbox d'identity.** Il est mesuré au premier relevé suivant la fin du script de commutation (environ +20 s). +47 s est donc un majorant pour RB4.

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
| Flyway | validation, 2 migrations | idem | idem |

## 7. e2e `@board`
| Passage | Amont T1 | Réussis / total | Échecs | Ignorés | Durée | 1ʳᵉ répétition |
|---|---|---|---|---|---|---|
| RB3 | board-service | **18 / 18** | 0 | 0 | 47,0 s | 18/18 |
| RB5 | Symfony | **18 / 18** | 0 | 0 | 70,8 s | 18/18 |
| RB7 | board-service | **18 / 18** | 0 | 0 | 44,6 s | 18/18 |

Fuite dans les sorties Playwright : 0 secret, 0 jeton.

## 8. Journaux (RB8)
Analyse faite en mémoire sur les journaux exportés avant chaque recréation de `web` et sur ceux des conteneurs finaux, mesure complémentaire comprise.

| Service | Lignes | Secret | JWT | Mot de passe de recette | `Bearer` | E-mail en `INFO` | 5xx | ERROR |
|---|---|---|---|---|---|---|---|---|
| board | 32 | 0 | 0 | 0 | 0 | **0** | 0 | 0 |
| web (écoutes 80 et 8088, 5 conteneurs) | 4 477 (4 357 requêtes, dont 853 sur 8088) | 0 | 0 | 0 | 0 | 0 | **0** (1ʳᵉ : 156) | — |
| identity | 52 | 0 | 0 | 0 | 0 | 0 | — | 0 |
| api | 377 | 0 | 0 | 0 | 0 | **7** (N1) | — | 7 (4xx « Uncaught » : 5 × 403, 2 × 409) |

Client de recette, hors sondes : 135 appels, 0 × 5xx.

## 9. Statut de B1 et de N1 à N4
| Point | Statut |
|---|---|
| B1 (502 sur identity) | **Résolu** : 0 × 5xx sur `/api/me` (156 à la 1ʳᵉ), identity jamais recréé |
| N1 (e-mails en `INFO`, Symfony) | **Inchangé** : 7 lignes du canal `security` (« Authenticator successful »), vidées par `fingers_crossed` sur 7 exceptions 4xx. Préexistant, hors board-service. Décision de Paul attendue (§14.6) |
| N2 (micro-coupure de `web`) | Toléré pour T1 (A7) : 1,0 et 1,8 s en RB4 et RB7, mais **3,0 s en RB2 (E1)**. 0 × 5xx dans tous les cas |
| N3 (Flyway dans les commandes) | **Fermé** : `verify` ×3 et `outbox-drain` ×1 ne font que valider (« validated 2 migrations »), sans aucune migration |
| N4 (libellé `symfony-invitations`) | Reporté (§14.6), sans effet : la destination désigne le claim par `web:8088`, servi tour à tour par Symfony et par board |

## 10. Suites
1. **Paul** : statuer sur E1 (seuil N2 dépassé une fois, sans 5xx) et sur N1. Si E1 est accepté, la répétition vaut critère de sortie pour T1 (§9 de l'ordre de travail).
2. **Manuel** : si Paul refuse E1, avancer le lot « rechargement de nginx sans recréation » (N2), puis rejouer RB2, RB4 et RB7.
3. **BackAli** : m1 et m2 de la revue U14, avant T2.
