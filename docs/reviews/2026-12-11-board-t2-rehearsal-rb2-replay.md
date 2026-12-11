# Répétition de T2 rejouée avec une charge réaliste (11/12/2026) : board-service sans défaut, Symfony seul produit encore des 500 et un doublon ; P8 non franchie, décision attendue

- Date : 11/12/2026, de 05:25 à 09:30 UTC environ. Exécution : Manuel ; analyse et décisions de méthode : Paul ; charge fixée par BackAli (workorder T2 §9, « Charge d'écriture : précision du 10/12/2026 »).
- Commit répété : `8ec276d`, images construites depuis ce commit. `ac469a7` en est un ancêtre (D-T2-F1).
- Suite de la [répétition du 10/12](2026-12-10-board-t2-t4-rollback-rehearsal.md), arrêtée en RB2 (V1 = 2 sous ≈ 450 op/s).
- Ce compte rendu ne contient que des nombres et des statuts : aucun secret, jeton, mot de passe ni e-mail.

## 1. Verdict

| Point | Verdict |
|---|---|
| Analyse de l'échec du 10/12 (étape 1) | **Charge, pas défaut de T2.** board-service verrouille les lignes `board_list` (`SELECT … FOR UPDATE`, `JdbcListCommands.java` l. 26-35 à `8ec276d`) avant de calculer les positions ; Symfony les lit et les décale sans verrou (`CardController.php` l. 147-201). Les doublons du 10/12 sont nés côté Symfony, avant la commutation |
| Défaut de board-service | **Aucun** sur 6 commutations de T2 sous charge (RB2 × 3, RB4 × 2, RB7 × 1) et 2 retours LIFO : 0 × 5xx servi par board, toutes les listes servies par board ont des positions contiguës, 0 `Transaction abandonnée`, outbox de board à 0 `FAILED` |
| Coupure à la commutation | **Tenue partout** : 0 × 5xx et 0 sonde sans réponse sur 4 routes, à chaque commutation (0,28 à 0,52 s) ; seuil figé : ≤ 5 |
| Répétition RB0–RB9 complète de T2 en un seul passage (P8) | **Non obtenue.** Meilleur passage : RUN5, RB0 à RB6 tenus, RB7 non probant (1 × 500 Symfony avant la commutation). Dernier passage : RUN6, RB0 à RB3 tenus, **arrêt en RB4 sur V1 = 1**, doublon créé par Symfony après le retour |
| T3 et T4 | **Non jouées** (T2 non franchie) |
| Production | Inchangée à chaque passage (6 conteneurs : mêmes `Id`, `StartedAt`, `RestartCount`) ; aucune commande de modification sur `taskora-*` |
| Nettoyage | 0 ressource `taskora-rehearsal` ; fichiers sensibles, worktree de répétition et verrou libérés |

**Constat central.** Avec 8 op/s (4 écrivains à 2 op/s sur 2 listes, ≈ 2 000 fois le trafic moyen réel), **Symfony seul** produit encore des interblocages (SQLSTATE 1020 « Record has changed since last read ») et, une fois, un doublon de position, par deux restaurations concurrentes servies par Symfony. board-service n'a jamais été en cause. Les critères de RB2, RB4 et RB7 incluent des phases servies par Symfony (20 s avant la commutation, ou après le retour) : avec cette charge, ils mesurent aussi le défaut connu de Symfony, que T2 ne corrige pas. Je ne relance pas une 7ᵉ fois pour obtenir un passage favorable : **la suite est une décision de l'utilisateur (§6).**

## 2. Charge appliquée (workorder T2 §9)

- 4 écrivains à cadence fixe de 2 op/s (8 op/s en tout, 4 op/s par liste), départs étalés de 0, 125, 250 et 375 ms.
- 2 listes neuves par phase, remplies de 20 cartes par un client séquentiel et contrôlées avant la charge.
- Mélange : création 30 %, déplacement dans la liste 30 %, déplacement vers l'autre liste 10 %, archivage et restauration 15 %, corbeille et restauration 15 %.
- 20 s avant et 20 s après la commande `taskora-upstream set`, soit environ 300 opérations par phase.
- Justification (BackAli) : 334 requêtes en 24 h côté `web` (≈ 0,004 req/s), 6 comptes réels ; selon l'utilisateur, l'application n'a pas d'utilisateurs (10/12). Marge : environ 13 fois une pointe supposée de 3 personnes actives.

## 3. Passages

| Passage | Arrêt | Cause | Nature |
|---|---|---|---|
| Phase A (matin) | — (RB0–RB2 tenus) | — | RB2 : 299 op, 0 × 5xx, V1 = V2 = 0, positions contiguës |
| Phase B | RB3 | 2 erreurs de séquence e2e : SC-CARD-051 et SC-COMMENT-020 exigent le cycle C1 → C4 → C3 → C2 de la CI | Méthode. **Décision de Paul** : ces deux tests sont exclus des passages autres que C1 (workorder T2 §9, précision du 11/12) ; 71 attendus en C2 ; preuve en CI |
| RUN2 | RB1 | SC-LIST-005 : délai dépassé sous une charge de l'hôte de 9 à 10 (processus hors projet) | Environnement. **Décision** : `--workers=2`, porte de charge < 8 avant chaque e2e et chaque commutation, toujours aucune relance |
| RUN3 | RB1 | `INVITATION_CLAIM_SECRET` défini dans le fichier de la répétition avec une valeur distincte : claims refusés (SC-IDENT-005) | Mise en place (voir risque R-CLAIM, §5) |
| RUN4 | RB1 | Mauvais amonts passés au lancement de l'e2e (refus du garde de configuration) | Exécution. **Décision** : un refus du garde peut être relancé une fois |
| **RUN5** | **RB7** | 1 × 500 servi par Symfony 7,8 s avant la commutation (1020) | **Non probant** selon le critère 1 ; commutation et phase board propres |
| **RUN6** | **RB4** | 1 × 500 servi par Symfony 8,6 s après le retour (1020) **et V1 = 1** : position 31 occupée par 2 cartes, restaurées toutes deux par Symfony | **Arrêt** : V1 en hausse, sans reprise possible. Le doublon vient de Symfony seul |

## 4. Mesures des passages RUN5 et RUN6

Charge de l'hôte (1 min) aux portes : de 2,4 à 7,9 (seuil < 8 ; une attente de 8 min en RUN6).

| Phase | Commutation | Sondes (4 routes) | Opérations (Symfony / board) | 5xx de la charge | p50 Symfony / board | `verify` | Positions des listes de la phase |
|---|---|---|---|---|---|---|---|
| RUN5 RB2 | 0,48 s | 4 × 186, 0 × 5xx, 0 sans réponse | 300 (155 / 145) | 0 | 17 / 9 ms | V1–V8 = 0 | 45/45 ; 54/54 |
| RUN5 RB4 | 0,31 s | 4 × 184, 0, 0 | 298 (151 board, 1 pendant, 146 Symfony) | 0 | 14 / 14 ms | V1–V8 = 0 | 45/45 ; 54/54 |
| RUN5 RB7 | 0,31 s | 4 × 184, 0, 0 | 299 (154 / 145) | **1 (Symfony, avant)** | 19 / 10 ms | V1 = V2 = 0 | 46/46 ; 53/53 |
| RUN6 RB2 | 0,52 s | 4 × 186, 0, 0 | 300 (155 / 145) | 0 | 19 / 10 ms | V1–V8 = 0 | 45/45 ; 54/54 |
| RUN6 RB4 | 0,29 s | 4 × 184, 0, 0 | 299 (152 board, 3 pendant, 144 Symfony) | **1 (Symfony, après)** | — | **V1 = 1**, exit 2 | **44 cartes / 43 positions** ; 55/55 |

- Chevauchement observé (écriture Symfony terminée après la première écriture board sur la même liste) : **0** à chaque commutation. Le cas « requête en vol pendant la commutation » n'a donc jamais été observé ; à 8 op/s, il ne survient pas en 40 s.
- Claim par `web:8088` pendant chaque phase : 404 conformes, 0 × 5xx.
- `web` et identity : mêmes `Id`, `StartedAt`, `RestartCount` = 0.

| e2e `@board` | Configuration | Résultat | Durée |
|---|---|---|---|
| RUN5 P1 (RB1) | C1 | **73 / 73**, 0 échec, 0 erreur, 0 ignoré | 300 s |
| RUN5 P2 (RB3) | C2, exclusion des 2 tests de cycle | **71 / 71** | 161 s |
| RUN6 P1 | C1 | **73 / 73** | 234 s |
| RUN6 P2 | C2, exclusion | **71 / 71** | 174 s |
| P3 (RB7) | C2 | **jamais joué** | — |

**RB5 (RUN5)** : tableau lisible par board (T1), carte lisible par Symfony, `attachmentCount` = 1, carte suivante créée par Symfony numérotée 2 puis 3, positions 0, 1, 2 contiguës (API et SQL). E31 constaté : `16:00:00Z` écrit par Symfony relu `16:00:00+01:00` (décalage connu, rien de pire qu'avant). **RB6 (RUN5)** : V1 à V8 = 0.

**RB8 (partiel, RUN5 et RUN6)** : journaux de board, api, web et identity : 0 jeton, 0 occurrence des secrets de la répétition, 0 e-mail en `INFO`, 0 `ERROR` hors 4xx fonctionnels d'api ; 0 `Transaction abandonnée`. Le seul 5xx de `web` à chaque passage est le 500 Symfony ci-dessus. Outbox de board : 0 `PENDING`, 0 `FAILED`. Outbox d'identity `symfony-invitations` : 0 `FAILED`. `board_tx_retry_exhausted_total` **illisible à `8ec276d`** : le port de gestion n'expose que `health` et le filtre JWT renvoie 401 sur le reste. Repli : comptage des lignes `WARN` « Transaction abandonnée », 0 partout.

## 5. Risques et écarts

| # | Point | Effet |
|---|---|---|
| R-SYM | Symfony, sans verrou, produit des 500 (1213, 1020) et des doublons de positions dès 8 op/s concurrentes. C'est un risque **antérieur à T2 et extérieur à elle**. Il persiste tant que Symfony écrit des positions : avant la bascule, après un retour arrière, et pour ses requêtes en vol au moment de la commutation | Au trafic réel (≈ 0,004 req/s), la probabilité est négligeable. C'est pourtant ce qui fait échouer les critères de RB4 et RB7 |
| R-CLAIM | `.env.example` liste `INVITATION_CLAIM_SECRET`. Avec une valeur distincte de `INTERNAL_SECRET_IDENTITY_TO_BOARD`, **tous les claims d'invitation sont refusés** et passent en `FAILED` (RUN3 : 214). En exploitation, le claim a été constaté fonctionnel à la bascule de T1 | À ajouter au pré-contrôle du runbook (comparaison par empreinte, sans affichage) |
| E-MET | `board_tx_retry_exhausted_total` illisible à `8ec276d` | Repli par les journaux. Pour la lire, il faut un changement de board-service (BackAli) |
| E-E2E | SC-CARD-051 et SC-COMMENT-020 exclus des passages de répétition autres que C1 (décision de Paul du 11/12) ; `--workers=2` | Les tests ne sont pas modifiés ; leur preuve reste la CI |
| E-CHEV | Chevauchement jamais observé | Le risque des requêtes en vol n'est **pas mesuré** par la répétition. Il reste estimé (BackAli : < 1 sur 100 000 par commutation au trafic réel) |

## 6. Décision demandée à l'utilisateur (U9-a, nouvelle forme)

1. **Critère sur les seules listes servies par board** (recommandation de Paul). Garder la même charge et juger RB2, RB4 et RB7 sur ce qui relève de T2 : 0 × 5xx servi par board, V1 = V2 = 0 **sur les listes écrites par board pendant la phase**, coupure au seuil. Les 500 et les doublons d'une phase servie uniquement par Symfony sont consignés comme R-SYM, sans arrêt. Effet : la répétition devient concluante pour T2 ; le défaut de Symfony est documenté, pas masqué.
2. **Charge Symfony réduite** : 1 écrivain par liste côté Symfony, toujours 4 op/s côté board. Effet : moins d'interblocages, mais le risque de la commutation reste aussi peu exercé.
3. **Gel court des écritures pendant la commutation (U9-a)** : supprime le risque des requêtes en vol. Il faut un développement : il n'existe pas aujourd'hui pour board.
4. **Accepter la preuve cumulée** des passages du 11/12 (RB2 tenu 3 fois, RB3 2 fois, RB4, RB5 et RB6 1 fois chacun ; RB7 et P3 jamais probants). Ce n'est pas un passage RB0–RB9 complet, au sens de P8.

Rien n'est relancé sans cette décision. T3 et T4 attendent T2.

## 7. Commandes et outillage (sans valeur secrète)

Comme au [compte rendu du 10/12](2026-12-10-board-t2-t4-rollback-rehearsal.md) §10, avec en plus :

| Usage | Commande ou règle |
|---|---|
| Fichier de la répétition | Variables du 10/12 seulement, **sans `INVITATION_CLAIM_SECRET` ni `INVITATION_CLAIM_URL`** |
| Ordre de mise en place | `ALTER TABLE identity.user_account AUTO_INCREMENT = 1000000` **avant tout compte**. Santé : api, identity, board et database `healthy` ; web et converter `running` |
| Liste de contrôle d'avant RB1 | AUTO_INCREMENT ; empreinte du secret de claim d'identity = `INTERNAL_SECRET_IDENTITY_TO_BOARD` ; marqueurs 6/6 ; ports 127.0.0.1 ; relevé de la production ; baseline à 0 ; `taskora-upstream show` |
| e2e | C1 : `E2E_BOARD_CONFIG=C1`, T2 à T4 `symfony`, `--grep @board --workers=2` (73) ; C2 : T2 `board`, plus `--grep-invert "SC-CARD-051\|SC-COMMENT-020"` (71) |
| Porte de calme | Charge sur 1 min < 8 avant chaque e2e et chaque commutation, 15 min d'attente au plus |
