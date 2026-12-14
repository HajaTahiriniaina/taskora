# Exercice de la variante B (G-T4-SQL) et RB0–RB9 de T4 (14/12/2026) : conforme, P4-T4 franchie

- Date : 14/12/2026, 13:28 à 14:23 UTC. Exécution : Manuel ; critères et verdict : Paul.
- Décision appliquée : **G-T4-SQL = variante B** (utilisateur, 14/12/2026, [decisions.md](../specs/decisions.md)) : `GRANT INSERT ON taskora.attachment TO 'board'@'%'; FLUSH PRIVILEGES`, sans `REVOKE`, sans rejeu de `db-init`.
- Commit répété : `8ec276d` (`ac469a7` ancêtre). Images `taskora-rehearsal-*` construites depuis ce commit (cache du 11/12 ; builds de 1 à 5 s) : api `e65c53a9b78e`, web `163bd3fbdf1c`, identity `6607ad47a263`, board `85032716e3d3`.
- Pile neuve `-p taskora-rehearsal`, fichier d'environnement jetable (sans `INVITATION_CLAIM_*`, `BOARD_GRANT_COMMENT_FILES=off`), `identity.user_account` à `AUTO_INCREMENT = 1000000` avant tout compte ; T1, T2, T3 sur `board:8080`, T4 et T5 sur `api:80`. Verrou Docker pris pour les builds et les étapes lourdes ; porte de charge (< 8 sur 1 min) avant chaque build, le `GRANT`, chaque commutation et chaque e2e.
- Ce compte rendu ne contient que des nombres et des statuts. Aucun fichier contenant un mot de passe n'a été affiché.

## 1. Verdict
| Point | Verdict |
|---|---|
| `GRANT` variante B | **Conforme** : 0 × 5xx, 0 sans réponse sur toutes les sondes ; seul droit ajouté `taskora.attachment INSERT` pour `board` |
| RB0–RB9 de T4 | **Réussi** en un passage, sans relance ni arrêt, 0 × 5xx |
| **P4-T4** | **Franchie** (Paul) |
| Production | Inchangée : 6 conteneurs `taskora-*-1`, mêmes `Id`, `StartedAt`, `RestartCount` avant et après (relevé de Manuel recontrôlé par Paul) ; checkout `8ec276d` propre |
| Nettoyage | 0 conteneur, 0 volume, 0 réseau, 0 image `taskora-rehearsal` (recontrôlé par Paul) ; fichiers jetables, dump, états e2e, baseline et worktree de répétition supprimés ; verrou libéré |

## 2. `GRANT` variante B (13:52:28 UTC)
- Commande exécutée en 0,24 s, code 0 (charge 7,60 à la porte, 7,34 à la commande).
- Droits de `board` et `identity` (`TABLE_`, `COLUMN_`, `SCHEMA_`, `USER_PRIVILEGES`) : 57 / 5 / 16 / 2 avant, 58 / 5 / 16 / 2 après. `diff` complet : `> T taskora.attachment INSERT (board)`. Contrôle direct : `INSERT`, `SELECT`.
- Sondes à 10/s avec jeton, ≈ 10 s avant et 20 s après :

| Route | Total | 5xx | Sans réponse |
|---|---|---|---|
| `/api/boards` (T1) | 307 | 0 | 0 |
| `/api/boards/0/cards` (T2, 404 attendu servi par board) | 307 | 0 | 0 |
| `/api/lists/{id}/cards` (T2, liste réelle) | 307 | 0 | 0 |
| `/api/me` | 307 | 0 | 0 |
| `/api/health` | 307 | 0 | 0 |
| Dense T1 (45 s) | 3 744 | 0 | 0 |
| Dense `/api/me` | 3 719 | 0 | 0 |

- Journaux depuis le `GRANT` : 0 `ERROR` sur board et identity, 0 « command denied ». Aucun conteneur recréé. `verify=check` : code 0, V1–V8 = 0.

## 3. RB0–RB9 de T4
| Étape | Mesure |
|---|---|
| RB0 / RB1 | Pile saine ; empreinte du secret de claim identique sur identity, api, board ; baseline avant le `GRANT`, V1–V8 = 0 |
| §6.2 | `/internal/storage/inspect` : 401 sans secret, 200 `{"objects":{"sonde.png":null}}` avec, 404 par l'écoute publique |
| Preuve d'amont E12 | Symfony 404 « The value for the "id" route parameter is invalid. » ; board 404 « Ressource introuvable. » |
| RB2 `set BOARD_T4_UPSTREAM=board:8080` | 0,44 s ; 6 routes × 185, 0 × 5xx, 0 sans réponse ; `verify` 0 ; 0 `ERROR` board |
| RB3 | e2e C4 **71/71** (198 s), fichiers compris ; 4 commentaires 201 servis par board, image collée et lien de fichier avec 1 pièce jointe chacun (**droit accordé par la variante B prouvé de bout en bout**) ; suppression par un autre membre 403 (E2) |
| RB4 retour | 0,45 s ; 6 × 185, 0, 0 ; outbox board `PENDING` 0, `FAILED` 0 ; `card_comment` 9 livrés |
| RB5 (via Symfony) | 2 pièces jointes écrites par board relues ; 4 commentaires supprimés (204), cascade à 0 ; pièce jointe de SC-BOARD-023 relue et supprimée |
| RB6 | V1–V8 = 0, code 0 |
| RB7 | `set` 0,40 s ; 6 × 185, 0, 0 ; droit `INSERT,SELECT` conservé ; e2e C4 **71/71** (198 s) ; relecture par board conforme |
| RB8 | 0 secret, jeton, e-mail en `INFO` ; 0 `ERROR` sur board, api, web, identity ; 0 × 5xx de `web` sur 22 522 lignes d'accès ; 0 × 503 de commentaire ; outbox `FAILED` 0 (board, identity) ; `card_comment` 17 livrés ; `RestartCount` 0 ; droits identiques à ceux d'après le `GRANT` |
| RB9 | Pile détruite (`down -v`, projet `taskora-rehearsal` seul) |

Charge aux portes : builds 7,78 / 7,23 / 6,73 / 6,28 ; pile 7,50 ; `GRANT` 7,60 ; RB2 7,81 (8,20 à la commande) ; RB3 5,46 ; RB4 6,68 ; RB7 7,31 puis e2e 7,40. Attente initiale de 13:29 à 13:46 (charge de 55 à 7,67) due à un autre agent, rien n'a été arrêté.

## 4. Écarts (aucun ne change le verdict)
1. Sondes authentifiées (outil de mesure du 11/12) au lieu de `sonde_start` sans jeton du §2.4, plus une route de liste réelle pour T2 : plus exigeant que le runbook.
2. RB2 : charge 7,81 à la porte, 8,20 à la commande (même situation qu'au 11/12, 9,16) ; la porte se juge avant la commande.
3. e2e : `SC-CARD-051` et `SC-COMMENT-020` exclus, comme le 11/12 ; 15 commentaires et 16 pièces jointes des e2e détruits avec la pile.
4. Aucune ligne d'accès pour `/internal/storage/inspect` dans les journaux d'`api` : son fonctionnement est établi par 401/200/404 et les 201 avec pièce jointe.
5. Claims identity `symfony-invitations` jusqu'à 29 `PENDING` pendant les e2e, 0 `FAILED`, revenus à 0.

## 5. Corrections reportées au runbook (§6.3)
- Relevé des droits : ajout de `USER_PRIVILEGES` (exigé par la décision, absent des commandes).
- Étape 7 : en production, un `taskora-db-init-1` `Exited (0)` ancien existe : comparer avant et après au lieu d'attendre zéro.
- Forme du `GRANT` : `'board'@'%'` (exercée) remplace `"board"@"%"` (jamais exercée).

## 6. Conséquences
- **P4-T4 franchie.** Le go de T4 reste soumis à P3-T4 (T2 puis T3 basculées, contrôles de T+1 h et T+4 h conformes), Q11 (D-T4-1 à D-T4-6, D-F-T4-1), G-T4-4, G-T4-5, G-T4-ENV et G-T4-6, chacun au moment de lancer.
- Avant le go de T2 restent inchangés : PC et ses contrôles (D-SURV-PC), P7, Q7.
