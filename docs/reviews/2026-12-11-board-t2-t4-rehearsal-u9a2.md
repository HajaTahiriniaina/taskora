# Répétitions RB0–RB9 de T2, T3 et T4 sous le critère D-U9-a-2 (11/12/2026) : T2 et T3 réussies ; T4 réussie en RB0–RB9, mais le rejeu de l'init SQL (variante A) fait servir 3 × 500 par board

- Date : 11/12/2026, après-midi (UTC). Exécution : Manuel ; critères et verdict : Paul.
- Décisions appliquées : **D-U9-a-2 = option 1** et **D-SURV-PC** ([decisions.md](../specs/decisions.md), 11/12/2026). Critère : [workorder T2](../specs/phase-3-board-workorder-t2.md) §9, « Critère D-U9-a-2 ».
- Commit répété : `8ec276d`, images construites depuis ce commit ; `git merge-base --is-ancestor ac469a7 8ec276d` : vrai (D-T2-F1).
- Une pile neuve `-p taskora-rehearsal` par tranche (mêmes images), fichier d'environnement jetable régénéré à chaque fois (sans `INVITATION_CLAIM_*`, R-CLAIM), `identity.user_account` à `AUTO_INCREMENT = 1000000` avant tout compte. Verrou Docker pris pour les 4 builds ; porte de charge de l'hôte < 8 avant chaque e2e et chaque commutation.
- Ce compte rendu ne contient que des nombres et des statuts : aucun secret, jeton, mot de passe ni e-mail. Aucun fichier contenant un mot de passe n'a été affiché.

## 1. Verdict

| Point | Verdict |
|---|---|
| T2, RB0–RB9 en un seul passage | **Réussi**, sans arrêt ni relance. Tenu aussi au sens des anciens critères : 0 × 5xx sur toute la charge, Symfony compris |
| T3, RB0–RB9 | **Réussi** |
| T4, RB0–RB9 | **Réussi** pour RB0 à RB9 ; **prérequis non conforme** : le rejeu de l'init SQL (variante A) a fait servir **3 × 500 par board** (sondes 10/s : 1 sur T1, 1 sur T2 ; 1 sur T1 en sonde dense) pendant sa fenêtre sans droits (§4.1). Écart à la consigne d'arrêt : voir §6 |
| Défaut de code de board-service | **Aucun** : les 500 du rejeu viennent du `REVOKE ALL` de `10-taskora-init.sh` (risque connu, runbook §0 point 4), pas du code de board |
| Production | Inchangée : 6 conteneurs `taskora-*-1`, mêmes `Id`, `StartedAt`, `RestartCount` au début et à la fin (relevé de Manuel recontrôlé par Paul) ; checkout `8ec276d` propre ; aucune commande de modification sur `taskora-*` |
| Nettoyage | 0 conteneur, 0 volume, 0 réseau, 0 image `taskora-rehearsal` ; fichiers jetables, états e2e, baselines et worktree de répétition supprimés ; verrou libéré |

## 2. T2 (critère D-U9-a-2)

Charge du workorder T2 §9 : 4 écrivains à 2 op/s (8 op/s), 2 listes neuves par phase, 20 s avant et 20 s après la commande. Amont de chaque opération : `board` si `X-Taskora-Backend: board` ; `symfony` si marqueur absent et `X-Powered-By: PHP/…` ; sinon `aucun` (Symfony n'émet pas de marqueur ; correction de l'outillage du 11/12 qui classait toute absence en `symfony`). **0 opération `aucun`** sur les trois phases.

| Phase | `set` | Sondes (4 routes) | Segment Symfony : op / 5xx / 4xx / p50 | Segment board : op / 5xx / 4xx / p50 | P0 / P1 / P2 (écarts par liste) | `verify` |
|---|---|---|---|---|---|---|
| RB2 | 0,29 s | 4 × 185, 0 × 5xx, 0 sans réponse | 156 / 0 / 0 / 17 ms | 144 / 0 / 0 / 10 ms | 0-0 / 1-0 / 0-0 | V1–V8 = 0 |
| RB4 | 0,89 s (charge 7,44) | 4 × 193, 0, 0 | 148 / 0 / 0 / 28 ms | 164 / 0 / 0 / 14 ms (8 op pendant la commande : 4 / 4) | 0-0 / 0-0 / 0-0 | V1–V8 = 0 ; outbox PENDING 0, FAILED 0 |
| RB7 | 0,29 s | 4 × 185, 0, 0 | 154 / 0 / 0 / 18 ms | 145 / 0 / 0 / 10 ms | 0-0 / 1-0 / 0-0 | V1–V8 = 0 |

- Critères B1, B2, B3 : tenus aux trois phases. 0 `Transaction abandonnée`, 0 `ERROR` board, 0 SQLSTATE dans api. Chevauchement observé : **0** aux trois commutations (toujours jamais observé).
- RB1 : baseline V1–V8 = 0 ; e2e C1 **73/73** (164 s). RB3 : e2e C2 **71/71** (160 s). RB7 : e2e C2 **71/71** (217 s). 0 échec, 0 erreur, 0 ignoré.
- RB5 (via Symfony) : `attachmentCount` = 1, cartes suivantes numérotées 2 puis 3, positions 0, 1, 2 contiguës ; E31 constaté (`16:00:00Z` relu `+01:00`). RB6 : V1–V8 = 0. RB7 : écritures de RB5 relues par board (positions contiguës, carte suivante numérotée 4, échéance relue en `+00:00`).
- RB8 : 0 secret, 0 jeton, 0 e-mail en `INFO` ; 0 `ERROR` ; 0 × 5xx de `web` ; outbox de board 0 `PENDING`, 0 `FAILED` ; claims d'identity 0 `FAILED` ; claims de sonde 404 conformes à chaque phase. `board_tx_retry_exhausted_total` toujours illisible à `8ec276d` (repli : 0 ligne `Transaction abandonnée`).
- **R-SYM** (consigné, sans arrêt) : 0 × 500 de Symfony. 2 écarts à P1, instantanés pris écrivains en marche pendant le segment Symfony : RB2, 1 liste (38 ouvertes, 37 positions distinctes) ; RB7, 1 liste (même forme). Les deux listes sont à 0 écart à P2 et aucun `verify` n'a monté : lecture non transactionnelle d'un état transitoire, ou doublon corrigé ensuite ; non tranché, sans effet sur le verdict.

## 3. T3

| Étape | Mesure |
|---|---|
| Preuve d'amont §2.7 (`POST …/labels`, couleur de 21 caractères) | Symfony : **500** `{"error":"Erreur interne du serveur."}`, aucune écriture ; board : **400** `{"error":"Couleur invalide."}`, aucune écriture. Le 500 est celui de la preuve, voulu ; seul 5xx de T3 |
| RB2 `set BOARD_T3_UPSTREAM=board:8080` | **0,46 s** ; sondes 5 routes × 185, 0 × 5xx, 0 sans réponse ; `verify` V1–V8 = 0 (V6 sans hausse) ; `web` et identity non recréés |
| RB3 | e2e C3 **71/71** (168 s) ; écritures par board : étiquette non-ASCII, 6 types de champs dont un `select` à 3 options non-ASCII, checklist de 3 éléments ; un 400 fonctionnel « URL invalide. » sur une URL non-ASCII (parité `FILTER_VALIDATE_URL`) |
| RB4 retour | 0,36 s ; 5 × 184, 0, 0 ; outbox inchangée |
| RB5 (via Symfony) | valeurs, options et étiquette relues à l'identique ; checklist complétée par Symfony : 4 éléments, ordre `position, id` stable, aucun perdu ; **E25 constaté** (positions 0, 1, 3, 3, rien de pire qu'avant) ; filtre `cf[...]` : 1 carte |
| RB6 / RB7 | V1–V8 = 0 / `set` 0,35 s, 5 × 184, 0, 0 ; e2e C3 **71/71** (226 s) ; relecture par board conforme |
| RB8 | 0 secret, jeton, e-mail ; 0 `ERROR` ; outbox `FAILED` 0 |

Écart de méthode : en RB5, la lecture « par Symfony » des valeurs passe par ses réponses à des écritures idempotentes (la fiche est servie par board puisque T2 l'est) ; elles ajoutent des activités `field_set`.

## 4. T4

### 4.1 Prérequis : rejeu de l'init SQL (variante A) et inspection du stockage
- `run --rm --no-deps -T -e BOARD_GRANT_COMMENT_FILES=on db-init` : 0,90 s, code 0, dernière ligne conforme (« fichiers de commentaire : on »). Droits de `board` : `TABLE_PRIVILEGES` de 54 à 55 lignes, seule différence `+ taskora.attachment INSERT` ; `COLUMN_`, `SCHEMA_`, `USER_PRIVILEGES` inchangés. Aucun conteneur recréé ; `verify` V1–V8 = 0 ensuite.
- **Fenêtre sans droits (mesurée pour la première fois)** : sondes 10/s : **T1 1 × 500 / 190, T2 1 × 500 / 190** (même instant), `/api/me` 0 / 190, santé 0 / 190, 0 sans réponse ; sonde dense (≈ 26 s) : **T1 1 × 500 / 4 591**, `/api/me` 0 / 4 523. Journal de board : 3 lignes `ERROR` « SELECT command denied to user 'board' » ; identity : 0.
- Lecture selon le runbook §6.3 (variante A seulement si 0 × 5xx sur identity **et** T1) : identity conforme, **T1 non conforme**. **La variante A est écartée** ; voir §7.
- `/internal/storage/inspect` : 401 sans secret ; 200 `{"objects":{"sonde.png":null}}` avec le secret lu dans le conteneur ; 404 par l'écoute publique.

### 4.2 RB0–RB9
| Étape | Mesure |
|---|---|
| Preuve d'amont E12 (`DELETE /api/comments/abc`) | Symfony : 404 `{"error":"The value for the \"id\" route parameter is invalid."}` ; board : 404 `{"error":"Ressource introuvable."}` |
| RB2 `set BOARD_T4_UPSTREAM=board:8080` | **0,38 s** ; 6 routes × 185, 0 × 5xx, 0 sans réponse ; V1–V8 = 0 ; 0 erreur d'inspection |
| RB3 | e2e C4 **71/71** (160 s), fichiers compris ; 4 commentaires servis par board (201), dont image collée et lien de fichier : 1 pièce jointe chacun (**droit `INSERT` prouvé de bout en bout**) ; suppression par un autre membre : 403 (E2) |
| RB4 retour | 0,54 s ; 6 × 186, 0, 0 ; outbox PENDING 0, FAILED 0 ; `card_comment` 9 livrés |
| RB5 (via Symfony) | pièces jointes écrites par board relues (2/2) ; 4 commentaires supprimés par Symfony (204), cascade : 0 pièce jointe ; pièce jointe de SC-BOARD-023 relue et supprimée |
| RB6 / RB7 | V1–V8 = 0 / `set` 0,38 s (charge 9,16 à la commande, 7,87 à la porte), 6 × 185, 0, 0 ; e2e C4 **71/71** (169 s) |
| RB8 | 0 secret, jeton, e-mail ; `ERROR` board = 3 et 5xx de `web` = 3, **tous dans la fenêtre du rejeu**, 0 depuis RB2 ; 0 × 503 de commentaire ; outbox `FAILED` 0 ; `card_comment` 17 livrés |

Écart : les commentaires et pièces jointes écrits par les tests e2e de RB3 (comptes synthétiques sans identifiants conservés) n'ont pas été supprimés par Symfony en RB5 ; seuls ceux du script de RB3 et de SC-BOARD-023 l'ont été. Détruits avec la pile.

## 5. Mesures reportées au runbook
- T3.5 : `set` 0,46 / 0,35 s ; T4.5 : 0,38 / 0,38 s ; retours 0,36 s (T3) et 0,54 s (T4) ; T2 : 0,29 / 0,89 / 0,29 s.
- §6.3 : fenêtre sans droits du rejeu : 1 × 500 sur T1 et sur T2 aux sondes 10/s, 0 sur identity.
- §2.7 : valeurs de Symfony et de board pour E22 (T3) et E12 (T4).

## 6. Écart à la consigne d'arrêt (Paul)
La consigne était : « un échec qui vient de board : arrêt ». Les 500 du rejeu sont **servis par board** ; Manuel les a lus comme la mesure demandée par le runbook §6.3 (prérequis, hors critère RB) et a poursuivi T4. Mon jugement : la cause est la procédure (`REVOKE ALL` du script d'init), pas board-service, et la consigne visait le code de board ; mais **la règle écrite imposait l'arrêt**. Conséquence retenue : **les résultats de RB0–RB9 de T4 sont consignés, mais P4-T4 n'est pas déclarée franchie** tant que l'utilisateur n'a pas tranché G-T4-SQL (§7). Aucune relance n'a été faite.

## 7. Conséquences
| Porte | Avis de Paul |
|---|---|
| **P8 (T2)** | **Franchie** sous D-U9-a-2 : passage complet RB0–RB9, aucun défaut de board, R-SYM consigné (0 × 500, 2 écarts transitoires à P1) |
| **P4-T3** | **Franchie** |
| **P4-T4** | **Non déclarée franchie** : RB0–RB9 tenus, mais le prérequis du droit `INSERT` par variante A sert des 500 sur T1 et T2. Recommandation : **variante B** (`GRANT INSERT ON taskora.attachment TO board@%` seul, sans `REVOKE`, sans fenêtre par construction), à faire décider par l'utilisateur (G-T4-SQL) puis à exercer une fois sur une pile de répétition, sondes T1, T2 et `/api/me` actives, avant le go de T4 |
| Restent dues avant le go de T2 | PC et ses contrôles de T+1 h et T+4 h (D-SURV-PC) ; P7 (mesure n° 2, Q1) ; Q7 (redémarrages du démon) ; go explicite de l'utilisateur au moment de lancer |
