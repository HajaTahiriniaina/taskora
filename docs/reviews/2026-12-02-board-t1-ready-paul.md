# T1 (board-service T0 + T1) prête pour la bascule : déclaration de Paul (02/12/2026)

Sources :
- [avis de sortie de T1](2026-12-01-board-t1-exit-paul.md) (réserves R1 à R3, plan §5) ;
- [`decisions.md`](../specs/decisions.md) U14 à U18 ; [`traceability.md`](../specs/traceability.md) (synthèse au 02/12/2026) ;
- [ordre de travail T0–T1](../specs/phase-3-board-workorder-t0-t1.md) §14 ; [`board-migration.md`](../architecture/board-migration.md) §5.3, §6, §9 ;
- CI réelle, lue avec `gh` le 02/12/2026 (et non d'après un compte rendu).

Référence déclarée : `main` à `fe15fd5` (fusion de la PR #14). L'arbre de `fe15fd5` est identique à celui de `a3ca1d4`, tête de la PR, sur laquelle la CI a tourné.

## 1. Levée des réserves

| Réserve | Contenu | Preuve | État |
|---|---|---|---|
| R1 [Utilisateur] | Écart E1 (micro-coupure de `web`) accepté, option (a) | décision **U16** | levée |
| R2 [Paul] | Matrice de traçabilité de T0 + T1 à jour | `9cc4ddd`, puis mise à jour du 02/12/2026 (§2) | levée |
| R3 [Utilisateur, puis Manuel] | PR, CI verte avec `board-compat` passes 1 à 3 et identity non redémarré, merge | PR #14 fusionnée le 02/12/2026 (`fe15fd5`), run `46831181779` (§2) | **levée** |

## 2. R3 : ce que la CI montre réellement

PR #14 (`feat/board-t1-claim-routing`), run `46831181779`, événement `pull_request`, conclusion `success` : 26 contrôles, tous verts, dont `ci-gate`.

| Job | Constat dans le journal |
|---|---|
| `board-service / board-build (verify)` | unitaires 449/449 (`NginxClaimListenerStaticTest` 8/8) ; IT 459/459 (`ClaimInvitationsIT` 20/20) ; 0 ignoré |
| `board-compat` | passe 1 : 21 tests `compat` (`ClaimFixedAddressCompatTest` 6, `BoardMirrorCompatibilityTest` 8, `RoutingCompatTest` 2, `CrossClaimCompatTest` 2, `CrossWritesCompatTest` 3), 0 échec, 0 ignoré. Passe 2 (T1 → `board:8080`) et passe 3 (retour `api:80`) : `RoutingCompatTest` + `ClaimFixedAddressCompatTest` 8/8 chacune. Contrôle « identity recréé ou redémarré » (`Id`, `StartedAt`, `RestartCount`) passé après les passes 2 et 3 |
| `backend / backend-phpunit` | `OK (170 tests, 615 assertions)`, dont `InternalSecretPerCallerTest` (S1–S10 d'U14) |
| `identity-build`, `identity-compat`, `identity-security`, `board-security`, images (Trivy), qualité | verts |
| `frontend-e2e-identity` (symfony, identity) | verts |
| SonarCloud (PR) | quality gate passée |

Après le merge, le run de `main` (`46835733093`, poussée de `fe15fd5`) est vert. Il ne rejoue ni `board-compat`, ni `backend`, ni Sonar : ces jobs sont ignorés sur une poussée. La preuve de R3 repose donc sur le run de la PR, à arbre identique.

Les e2e `@board` ne sont **pas** dans cette CI : le job `frontend-e2e-board` n'existe toujours pas. Leur preuve reste locale et en répétition (18/18 ×3). C'était déjà admis dans l'avis de sortie : ce n'est pas un bloquant pour T1, mais ce le sera pour T2 (voir l'ordre de travail de T2).

Intégrité des tests entre la référence revue (`68225f2`) et la tête de la PR (`a3ca1d4`) :
- seuls des **ajouts** de tests, tous issus du correctif A1 (PR #13, revue acceptée) ;
- aucun test d'U14 modifié ;
- `a3ca1d4` ne touche que `.github/workflows/board-compat.yml` : avant les tests, l'`AUTO_INCREMENT` d'identity est placé à 1 000 000, comme en production après la reprise (backend-hexagonal.md, ids). Le test reste inchangé. Ce commit n'a pas été relu par un BackReviewer. Je l'ai relu : il aligne l'environnement de CI sur l'exploitation, sans affaiblir le test.

Scénarios passés à `validé` dans la matrice : **SC-BOARD-022, SC-BOARD-030, SC-IDENT-005 (T1)**. Aucun autre scénario n'attendait cette preuve.

Bilan des 37 scénarios de T0 + T1 :
- **34 validés** : 21 critiques, 11 importants, 2 secondaires ;
- **3 partiels** : SC-BOARD-023 (critique, e2e sur amonts mixtes, prévu avec T2), SC-BOARD-026 (important, N1), SC-BOARD-019 (secondaire, e2e seul) ;
- **0 sans test**.

SC-BOARD-023 est critique et reste partiel, mais sa partie backend est `validé` (`CrossWritesCompatTest` en CI, RB3 → RB5 → RB7). Seul l'e2e manque, et l'avis de sortie (§4.2, point 3) l'a déjà accepté pour T1.

### 2.1 Mention A1 (Sonar S5998 et S5852 sur `PhpEmailValidator` d'identity)
- **Vérifié** :
  - analyse SonarCloud de la PR #13 (job `identity-sonar`, run `46662485959`) : `QUALITY GATE STATUS: PASSED`, **0 nouveau problème, 0 hotspot** ;
  - l'exclusion `e3` (`java:S5998`) est retirée de `services/pom.xml` : Sonar n'avait donc plus de quoi masquer la règle ;
  - la classe a été largement réécrite dans cette PR (285 lignes ajoutées, 44 supprimées) : ses lignes comptaient comme « nouveau code ».
- **Restant à vérifier** : l'analyse **après merge**, sur la branche `main`. Le job `identity-sonar` ne tourne que sur `pull_request` (`identity-service.yml`, condition `github.event_name == 'pull_request'`) ; il est `skipped` sur les poussées vers `main` (`9f8af33` et `fe15fd5`). Aucun contrôle ne prouve donc l'absence de S5998 et S5852 sur toute la classe dans la branche principale. Les lignes inchangées pourraient en porter.
- Action : demande à Manuel (`docs/ci/requests/`) d'une analyse Sonar sur les poussées vers `main`, ou contrôle manuel du tableau de bord SonarCloud de la branche `main` (règles S5998 et S5852, fichier `identity/domain/model/PhpEmailValidator.java`). **Non bloquant pour la bascule de T1** : le correctif de sécurité est prouvé par les tests de temps borné, qui sont verts en CI.

## 3. Critères de sortie de T1 (spec §11.1)

| # | Critère | État |
|---|---|---|
| 1 | Critiques `validé` | oui, sauf la ligne e2e de SC-BOARD-023 (acceptée, §2) |
| 2 | Importants au moins `vert` | oui (SC-BOARD-026 : `validé` côté board, partie `api` = N1, hors bascule) |
| 3 | Miroir T1 vert en CI (`board-compat`) | oui (run `46831181779`) |
| 4 | e2e `@board` T1 verts sur les deux amonts | oui en local et en répétition ; pas en CI (job absent) |
| 5 | BackReviewer sans bloquant, tests intacts | oui (revues T0–T1 boucle 2, U14, A1) ; intégrité vérifiée (§2) |
| 6 | Répétition RB0–RB9 réussie | oui au sens d'U16 (E1 accepté) |
| 7 | `verify` vert, outbox sans `FAILED` | oui en répétition (×3) |
| 8 | PHPUnit des endpoints internes, SC-IDENT-005 | oui, en CI |

## 4. Déclaration

**[Paul] T1 (board-service, socle T0 et tranche T1) est déclarée prête pour la bascule** à la référence `fe15fd5`.

Cette déclaration n'autorise ni le déploiement ni la bascule. Chacun reste soumis à l'accord explicite de l'utilisateur au moment de le lancer.

## 5. Conditions d'exploitation restantes

1. **U17 : une seule fenêtre annoncée.** Elle couvre le déploiement du lot U14 puis la bascule de T1. Date et environnement cible **restent à fixer** par l'utilisateur. Annonce à T-24 h, hors heures de pointe (U9-a).
2. **Ordre de déploiement `api` → `web` → identity** (avenant §14), images construites depuis `fe15fd5` :
   - `api` porte U8-a et le claim qui accepte le secret d'identity ;
   - `web` porte l'écoute interne 8088 ;
   - identity est recréé **en dernier**.
3. **U15 : coupure unique d'identity**, d'environ 7 s (connexion et inscription), annoncée. Elle n'a lieu qu'une fois. Ensuite, L5 s'applique à toute commutation de T1 : identity n'est plus jamais redémarré.
4. **Contrôles du déploiement**, tous verts **avant** la bascule (sinon, report de la bascule, U17) :
   - `INVITATION_CLAIM_URL` d'identity = `http://web:8088` ;
   - empreinte du secret envoyé par identity égale à celle de `INTERNAL_SECRET_IDENTITY_TO_BOARD` ;
   - claim de Symfony joignable par `web:8088` ;
   - outbox d'identity : 0 `FAILED` ;
   - `Id` et `StartedAt` d'identity relevés.
5. **Bascule** (board-migration.md §6.1) : `verify=baseline` à T-10 min, puis commutation de `web` seule, puis contrôles à chaud (parcours, requêtes marquées, `verify=check`).
6. **U16 : sondes et seuils.** Pendant chaque commutation, les sondes de la répétition tournent : 10 requêtes/s sur `/api/boards`, `/api/me` et `/api/health`. Durée sans réponse et nombre de 5xx sont consignés dans le compte rendu de bascule.
   - Attendu : 1 à 3 s sans réponse, 0 × 5xx. Seuil de référence inchangé pour la suite : 2,0 s.
   - **Au-delà de 5 s, ou dès une 5xx**, aucune nouvelle commutation (ni retour arrière, ni re-bascule) sans analyse, sauf incident fonctionnel. Le lot nginx (N2 + m1) passe alors en priorité.
7. **Surveillance de 48 h** (board-migration.md §9) :
   - `verify` à T+1 h, T+24 h et T+48 h ;
   - 5xx de la tranche ;
   - outbox de board : `PENDING` > 60 s, `FAILED` ≥ 1 ;
   - claims d'identity : `PENDING` > 120 s, `FAILED` ≥ 1.
   
   Retour arrière sur seuil, puis compte rendu à l'utilisateur.

**État au 07/12/2026 (Paul)** — points 1 à 6 exécutés sur la pile locale `taskora` ([compte rendu de bascule](2026-12-07-bascule-identity-t1.md)) : point 1 sans annonce à T-24 h (fenêtre fixée par l'utilisateur) ; point 3 : coupure d'identity ≈ 12 s avec 31 × 502 sur 39 sondes, au lieu de ≈ 7 s ; point 4 : contrôles verts ; point 5 : bascule à 06:24 UTC, `verify` vert ; point 6 : 2,6 s sans réponse, 0 × 5xx (dans la plage d'U16). Point 7 : T+1 h vert ; T+24 h et T+48 h **à venir**. La surveillance n'est pas terminée.

## 6. Hors périmètre de la bascule de T1

Aucun de ces points ne bloque la bascule. Aucun ne doit être déployé dans sa fenêtre ni pendant sa surveillance de 48 h.

| Point | Contenu | Moment |
|---|---|---|
| **N1** | E-mails dans des lignes `INFO` du canal `security` de Symfony (défaut préexistant). Circuit BackAli en cours (tests PHPUnit) | déploiement (recréation de `api`) après les 48 h de T1 ; **prérequis de la bascule de T2** |
| **N2** | Rechargement de nginx sans recréation de `web` (fin de la micro-coupure E1) | après les 48 h de T1, **avant la répétition de T2** ; mini-répétition de T1 (RB2, RB4, RB7, RB8) avec le nouveau mécanisme avant son déploiement |
| **m1** | Écoute 8088 : `limit_except POST`, `proxy_pass` à chemin fixe, texte d'A1 aligné | dans le même lot que N2 |
| **m2** | Un seul prédicat pour le mode commande de board-service (Flyway jamais lancé par `--board.verify.baseline-file` seul). Circuit BackAli en cours | **avant le premier déploiement d'une image de board-service qui porte une migration Flyway de T2** ; prérequis de T2 |
| **Q4** | Retrait d'`INTERNAL_API_SECRET` sur le claim de Symfony | après 48 h stables du lot U14 **et** la fin de la surveillance de T1 ; contrôle préalable des empreintes ; pas un prérequis de T2 ; jamais dans la fenêtre d'une bascule |

Également hors bascule : la vérification Sonar de `main` (§2.1) et le job CI `frontend-e2e-board` (exigé pour T2).

## 7. Points à arbitrer par l'utilisateur

1. **Date et environnement de la fenêtre U17** (déploiement du lot U14 + bascule de T1).
2. **Accord au moment de lancer** : le déploiement, puis la bascule, chacun donné au moment de le lancer.
3. **Contrôle Sonar de `main` (A1)** : deux voies possibles.
   - Vous consultez vous-même le tableau de bord SonarCloud de la branche `main`.
   - Vous laissez Manuel ajouter une analyse sur les poussées vers `main`. C'est une modification de la CI : elle demandera une PR, donc votre accord pour le push.
