# Recette de la tranche T5 de board-service (BackAli, 10/12/2026)

- Ordre de travail : `docs/specs/phase-3-board-workorder-t5.md` §9. Branche `feat/board-t5`, tête recettée `317bb4e` (code `234a055`), base `origin/main` `860b4b0`.
- Rapports reçus : `docs/reviews/2026-12-10-board-t5.md` (BackReviewer, boucles 1 et 2, ACCEPTÉ, 0 bloquant, 0 majeur restant) ; `docs/reviews/2026-12-10-board-t5-front.md` (FrontReviewer, ACCEPTÉ, 0 bloquant).
- Méthode : relecture des rapports, des commits et des tests ; contrôle d'intégrité par `git log`/`git diff` ; contrats analysés par PyYAML. **Aucune exécution Maven, PHPUnit ni Docker par BackAli** (machine à un load d'environ 30). Les exécutions citées comme « locales » sont celles de BackReviewer, BackTesteur et BackCodeur, telles qu'elles figurent dans leurs rapports.

## 1. Verdict

**Recette prononcée sous réserve de la CI.** Rien ne s'oppose à la poussée. Les critères 3 (pour l'intégrité) et 6 sont prouvés en local. Les critères 1, 2, 4 et 5 dépendent des jobs `board-build (verify)`, `backend` (PHPUnit), `board-compat` et `frontend-e2e-board`, qui n'ont pas été rejoués en entier en local. Le critère 7 viendra plus tard (porte P3-T5).

## 2. Critères du §9

| # | Critère | Prouvé localement | À prouver en CI | Verdict |
|---|---|---|---|---|
| 1 | Critiques `validé` : SC-TRASH-005, 006, 008, 011, 012, 016, 017 | 008 : `TrashPurgeSelectionTest` (42 tests, MariaDB Testcontainers) et `TrashDisplayOracleTest` verts (écarts d'affichage Q-T0-2 et Q-T0-3 figés, hors T5) ; 012 : `PurgeCadenceTest`, `FileTrashPurgeSwitchTest`, `ExpiredTrashPurgeServiceTest`, `T5ArchitectureTest` verts, `TrashPurgeLoopScriptTest` vert sur 3 passes (BackTesteur), `TrashPurgeSwitchIT` et `TrashPurgeSchedulerIT` verts après `234a055` (rapportés par BackCodeur) ; 005, 006 et 016 : `PurgeTrashServiceTest`, `PurgeModeTest` verts | 005/006 : `PurgeCardIT`, `PurgeListIT`, `PurgeBoardIT`, `T5MirrorCompatibilityTest`, e2e `board-t5.spec.ts` ; 011 : `PurgeOutboxAtomicityIT` ; 012 : observations « exactement un exécutant » de `board-compat` (passes 2, 3, 6, 7), puis RB (critère 7) ; 016 : `T5AccessMatrixIT`, e2e ; 017 : `InternalStorageReleaseTest` (PHPUnit), `SymfonyStorageReleaseClientIT` | **à prouver en CI** ; le statut `validé` revient à Paul après la CI |
| 2 | Importants au moins `vert` : SC-TRASH-013, 014, 018, 019, SC-BOARD-022, 023, 026 ; secondaire SC-TRASH-015 | 018 : `StorageKeysTest` vert | 013 : `PurgeRestoreConcurrencyIT` (tag `concurrency`, 50 exécutions) ; 014 : `LargeBoardPurgeIT` (tag `volume`, durée à consigner, U5) ; 018 : `PurgeKeysIT` ; 019 : `OutboxLeaseIT` ; SC-BOARD-022 : `RoutingCompatTest#t5Routes` et `#t5NeighboursStayOnTheirTranche` (9 passes) ; 023 : `T5CrossWritesCompatTest`, `board-t5-rollback.spec.ts` ; 026 : `T5LogHygieneIT` et contrôle de fuite `t5-secret-`/`uploads/` ; 015 : `PurgeCascadeIT` | **à prouver en CI** |
| 3 | Non-régression T1–T4 verte, sans test modifié (hors (a)) | **Intégrité prouvée** : depuis `860b4b0`, seuls (a) `c8118f4` et `45b7133` touchent des tests de T1 à T4, dans la liste de §B11.9 plus deux ajouts acceptés (m6) ; depuis `532874b`, seuls `fd5efcf` et `feb8cc7` (type B, acceptés ci-dessous) et `6099c91` (e2e front) touchent des tests ; `git diff feb8cc7..HEAD` sur `services/board-service/src/test`, `backend/tests` et `frontend/e2e` est vide ; fichiers « ne pas toucher » intacts ; aucun `@Disabled` ni `assume*`, `pom.xml` inchangés (BackReviewer §4) | « verte » : `./mvnw -B verify` complet de board-service, PHPUnit complet, `board-compat` passe 1 (T1 à T5 sur Symfony) | intégrité **prouvée** ; vert **à prouver en CI** |
| 4 | Miroir T5 vert en CI ; divergences limitées au §1.6 | `T5_INTENTIONAL_DIVERGENCES` = 3 entrées exactement (E12, erreurs de stockage rejouées, découpage en 5 000 clés), constantes de T1 à T4 inchangées (BackReviewer §5) | `T5MirrorCompatibilityTest` en passe 1 de `board-compat`, garde `COMPAT_REQUIRED_T5` (au moins un test, 0 ignoré) | divergences **prouvées** ; vert **à prouver en CI** |
| 5 | e2e `@board` verts sur C0 à C5 en CI | `npm run lint`, `npx tsc -p e2e` verts ; listage de 81 tests dans chacune des 6 configurations (FrontReviewer) | `frontend-e2e-board (C1, C5, C4, C3, C2, C0)` | **à prouver en CI** |
| 6 | Rapports BackReviewer et FrontReviewer sans bloquant ; intégrité prouvée | Deux rapports ACCEPTÉ, 0 bloquant ; M1 et M2 du back levés à la boucle 2 ; intégrité : critère 3 | — | **prouvé** |
| 7 | Répétition RB0–RB9 de T5, portes P3-T5 à P5-T5 | — | — | plus tard |

## 3. Commits de test acceptés (type B, §B11 point 9)

- `fd5efcf` : les 7 corrections autorisées par Paul. Chacune corrige une erreur du test ou le durcit (comparaison assertion par assertion : revue T5 §4). Accepté.
- `feb8cc7` : bornes de `TrashPurgeLoopScriptTest` (M1). La borne basse vaut la résolution d'une seconde du script, et la borne haute est proportionnée à la charge. Accepté. m8 (l'intervalle est peu discriminé) est renvoyé à BackTesteur, sans urgence.
- Accepté d'avance, sous condition : la régénération de `t5-threshold.json` (B-ADR-17 point 14.5).

## 4. Contrat

`1e5129a` (BackTesteur) est **entériné**. Il met entre guillemets les descriptions 204 de `purgeTrashedList` et `purgeTrashedBoard`. Une virgule dans un mappage en ligne rendait le YAML invalide, et `OpenApiValidationFilter` refusait alors de charger le contrat. Le sens est inchangé. Les 7 contrats de `docs/contracts/openapi/` passent maintenant l'analyse PyYAML. L'erreur venait de ma publication à l'étape 0 (`773c9d1`), faite sans analyse syntaxique. Pour les prochaines tranches, l'analyse YAML de chaque contrat fera partie de l'étape 0, avant le commit. La CI la couvrait déjà indirectement : `board-build` charge le contrat.

## 5. Arbitrages des mineurs (B-ADR-17 point 14)

| Point | Décision | Suite |
|---|---|---|
| m1 | Entériné : libération par le relais planifié de 5 s seulement | aucune |
| m2 | Les signatures publiques changées sont consignées ici : `PendingMessage` + `lease` ; `OutboxPort.markDelivered`, `markFailed` et `reschedule` rendent `boolean` ; `OutboxPort.append(StorageKeysReleased)` ; `OutboxDeliveryService(…, StorageReleasePort, …)` ; `BoardProperties.Purge` passe de 1 à 5 composants ; `BoardAccessPolicy` : `requireOwnerOfTrashedBoard(boolean, boolean, Role)` et `requireManagerOfTrashedChild`. Elles sont conformes à B-ADR-17 points 1 et 7 | aucune |
| m3 | La garde d'empreinte est conservée et l'oracle sera régénéré | BackTesteur, avant la répétition RB |
| m4 | Entériné : connexion du pool commun ; un `DataSource` dédié devient obligatoire si le pool descend sous 6 | aucune |
| m5 | En observation | répétition RB |
| m6 | Accepté, consigné dans §B11 point 9 | aucune |
| m7 | Option (a) : exposer `metrics` sur le port de gestion | BackCodeur (une ligne de `application.yml`), avant la répétition RB |
| m8 | Renvoyé | BackTesteur, sans urgence |
| Front M1 | La décision sur le plan du volet SC-BOARD-023 (C1 → C5, C5 → C4, C2 → C0) n'est pas tracée | Paul et FrontPierre : `decisions.md` et `frontend.md` §12.8 |

## 6. Attendus du premier passage en CI

- La durée de `board-compat` doit rester sous l'objectif de 13 min. Au-delà de 20 min, une alerte part vers BackAli et Paul.
- La durée de `LargeBoardPurgeIT` est à consigner. Si `board-build` dépasse 20 min, le signaler (le tag n'est jamais retiré).
- Le contrôle de fuite `t5-secret-`/`uploads/` doit être vert.
- `PENDING = 0` et `FAILED = 0` sur `symfony-storage` après les passes 3 et 7.
- `board-security` (OWASP) et Sonar doivent être verts s'ils sont actifs.
- Un échec de `TrashPurgeLoopScriptTest` sous charge est à rapporter avec le journal, sans relâcher les bornes.
