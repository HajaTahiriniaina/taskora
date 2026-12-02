# Sortie de T1 (board-service T0 + T1) : avis de Paul (01/12/2026)

Sources :
- [1ʳᵉ répétition](2026-12-01-board-t1-rollback-rehearsal.md), échouée sur B1 ;
- [revue du lot U14](2026-12-01-board-u14-claim-routing.md), acceptée sans bloquant (m1 à m6) ;
- [2ᵉ répétition](2026-12-01-board-t1-rollback-rehearsal-2.md), échouée à la lettre sur E1 seulement ;
- [`decisions.md`](../specs/decisions.md) U11 à U15 ; [ordre de travail T0–T1](../specs/phase-3-board-workorder-t0-t1.md) §8, §9 et §14 ; [`board-migration.md`](../architecture/board-migration.md) §6 à §9 ; [`traceability.md`](../specs/traceability.md).

Référence examinée : `68225f2` (branche `feat/board-t1-claim-routing`, 14 commits au-dessus de `main`, **non poussée**).

Dans ce document, **[Paul]** marque une décision que je prends dans mon rôle. **[Utilisateur]** marque un arbitrage qui revient à l'utilisateur : acceptation d'un risque visible par les utilisateurs finaux, action en exploitation, push ou merge.

## 1. E1 : micro-coupure de `web` à 3,0 s en RB2 (seuil A7 : 2,0 s)

### 1.1 Constat
| Mesure | Coupure sans réponse | Commande `docker compose` | Charge de l'hôte (1 min) | 5xx |
|---|---|---|---|---|
| RB2 (→ board) | **3,0 s (29 sondes)** | **4,10 s** | 6,6 à 9,4 | 0 |
| RB4 (→ Symfony) | 1,0 s | 1,16 s | 6,8 | 0 |
| RB7 (→ board) | 1,8 s | 2,01 s | **63,3** | 0 |
| Mesure complémentaire | 1,1 s | 1,16 s | 5,9 | 0 |
| 1ʳᵉ répétition (×3) | 1,5 à 1,7 s | 1,8 à 1,9 s | — | 0 sur T1 |

Ma lecture :
- La coupure suit la **durée de la commande** de recréation, pas la charge. RB7, sous une charge de 63, reste à 1,8 s. L'hypothèse « hôte chargé » du rapport n'est donc **pas démontrée** : la cause de la commande à 4,10 s reste inconnue. Il pourrait s'agir de la première recréation après le démarrage ou d'une lenteur du moteur Docker de l'hôte de recette.
- Sur 7 recréations mesurées, 6 sont sous le seuil et 1 seule le dépasse. Le mécanisme est le même que celui accepté en phase 1 (N1) et en A7 : fermeture et réouverture des écoutes de `web`, **sans aucune 5xx**.
- La mesure de recette ne se transpose pas telle quelle en exploitation, où l'hôte, le moteur Docker et la charge sont différents.

### 1.2 Options et risque pour l'utilisateur final
| Option | Effet sur T1 | Risque pour l'utilisateur final |
|---|---|---|
| **(a)** Accepter l'écart pour T1 : seuil inchangé, constat consigné comme mesure isolée | T1 prêt dès les autres réserves levées (§5) | À chaque commutation de T1 (bascule, et retour arrière éventuel), toutes les requêtes vers `web` restent **sans réponse pendant 1 à 3 s** : pages, API, connexion, inscription. Côté utilisateur : un chargement qui échoue ou un message d'erreur réseau, puis un nouvel essai qui réussit. Une requête qui n'obtient pas de connexion n'est pas exécutée : pas de doublon côté serveur. Les claims d'identity sont rejoués par l'outbox. Exposition faible : 1 à 2 commutations pour T1, annoncées et hors heures de pointe (U9-a). |
| **(b)** Relever le seuil N2 (par exemple à 3,0 s) | Même effet immédiat que (a) | Identique à (a) pour T1. Mais le critère s'affaiblit pour T2 à T5 (4 tranches, au moins 4 bascules de plus) sur la foi d'**un seul** échantillon dont on ignore la cause. Une dégradation réelle passerait inaperçue. |
| **(c)** Exiger d'abord le lot « rechargement de nginx sans recréation » (Manuel), puis rejouer RB2 | T1 retardé : lot d'infra, test statique adapté, revue et 3ᵉ répétition (estimation : plusieurs jours) | Coupure ramenée à environ 0 s (rechargement en douceur) pour la bascule de T1. Mais le **mécanisme de commutation change juste avant la bascule** : un fichier monté remplace l'environnement du conteneur, et cela touche `IDENTITY_UPSTREAM` et `BOARD_T1…T5_UPSTREAM`. Ce lot introduit un nouveau mode de panne, le retour silencieux à l'ancien amont après un redémarrage de `web`, qui n'a jamais été répété. Le déploiement du lot recrée lui-même `web` une fois : même micro-coupure. |

### 1.3 Recommandation
- **[Paul] Recommandation (a)**, avec **seuil A7 inchangé (≤ 2,0 s, ≤ 20 sondes)** pour T2 à T5. Je refuse (b) : on ne relève pas un seuil sur un échantillon isolé dont la cause n'est pas expliquée.
- Le gain de (c) sur T1 (passer de 1 à 3 s à 0 s, pour une ou deux commutations annoncées) ne justifie ni le retard ni le risque de changer le mécanisme de commutation juste avant la bascule. Ce lot reste exigé **avant T2** (§3).
- Deux conditions accompagnent (a) pour la bascule réelle de T1 :
  1. Les sondes de la répétition (10 requêtes/s sur `/api/boards`, `/api/me` et `/api/health`) tournent pendant la commutation en exploitation. Durée et 5xx sont consignés dans le compte rendu de bascule.
  2. Si la coupure dépasse **5 s** ou s'il y a **au moins une 5xx**, il n'y a pas de nouvelle commutation (ni retour arrière ni re-bascule) tant que l'analyse n'est pas faite, sauf incident fonctionnel. Le lot nginx passe alors en priorité.
- **[Utilisateur] Arbitrage demandé** : l'acceptation de (a) vaut acceptation d'un critère de sortie (§11.1, point 6 : « répétition réussie ») non tenu à la lettre, avec un effet visible par les utilisateurs (1 à 3 s sans réponse par commutation). Pour R8 en phase 1, c'est l'utilisateur qui a tranché ; je lui laisse donc la décision, avec ma recommandation (a).

## 2. N1 : e-mails dans 7 lignes `INFO` du canal `security` de Symfony

- **[Paul] Non bloquant pour T1 ; suite séparée, à livrer avant la bascule de T2.** Raisons :
  - Le défaut existe déjà en exploitation et n'est pas introduit par board-service. SC-BOARD-026 (board et nginx) est conforme : 0 e-mail dans board, `web` et identity.
  - La bascule de T1 réduit même l'exposition : les routes T1 quittent Symfony.
  - Bloquer T1 sur ce point n'apporterait aucune protection pendant l'attente.
  - C'est en revanche une donnée personnelle dans les journaux (§14, exigences non fonctionnelles). Il ne faut pas le laisser traîner.
- **[Paul] Proposition de BackAli acceptée sur le principe**, avec trois compléments :
  1. **Test d'abord** (BackTesteur, PHPUnit) : configuration `prod` et parcours authentifié qui provoque 400, 403 et 409. Attendu : journaux capturés avec 0 e-mail au niveau `INFO` ou en dessous ; une 500 vide toujours le tampon (le diagnostic des vraies erreurs est conservé).
  2. `"!security"` retire le canal du gestionnaire `main` : les événements de sécurité de niveau `warning` et au-dessus doivent rester journalisés par un gestionnaire dédié, au niveau `warning`. Ce gestionnaire ne doit pas reprendre l'identifiant de l'utilisateur ; à vérifier par le même test.
  3. Les 401 et 403 exclus du `fingers_crossed` restent visibles dans le journal d'accès de nginx (§9 de board-migration.md, signal « 404/403 inhabituels ») : la détection d'abus est conservée.
- Circuit : BackAli (BackTesteur → BackCodeur → BackReviewer). Le déploiement recrée `api` : à placer **hors** de la fenêtre de bascule de T1 et de sa surveillance de 48 h.
- Le scénario de rattachement est SC-BOARD-026 (attendu étendu à `api`). Pas de nouvel identifiant.

## 3. Place dans le plan : lot nginx (N2) avec m1, m2 et Q4

| Point | Contenu | Place | Décision |
|---|---|---|---|
| **Lot N2 + m1** (Manuel ; BackTesteur pour le test statique) | Source de configuration persistante (fichier monté), `nginx -t` puis `nginx -s reload`, garde contre le retour silencieux à l'ancien amont après un redémarrage, contrôle par le marqueur. m1 dans le même lot : `limit_except POST` (ou 404 sur les autres méthodes), `proxy_pass $claim_upstream/internal/invitations/claim;`, texte de §14.1 A1 aligné. `NginxClaimListenerStaticTest` adapté **avant** le code. C'est une modification de test autorisée, à durcir et non à affaiblir, à inscrire par BackAli dans la liste du BackReviewer. | **Après la bascule de T1 et ses 48 h, avant la répétition de T2.** La répétition de T2 doit se faire avec le mécanisme définitif. Le lot change aussi la procédure de retour arrière de **T1** : il faut une mini-répétition de T1 (RB2, RB4, RB7, RB8) avec le nouveau mécanisme avant son déploiement en exploitation. Elle peut être jouée dans la même stack que la répétition de T2. | [Paul] : je **demande** ce lot (A7 : « si Paul le demande »). Seuil cible proposé, HYPOTHÈSE à confirmer par la mesure de Manuel : **0 × 5xx et ≤ 5 sondes sans réponse (0,5 s)** par commutation. |
| **m2** (BackAli → BackTesteur → BackCodeur → BackReviewer) | Un seul prédicat pour le mode commande ; test « préfixe seul » (`--board.verify.baseline-file` sans `--board.verify`) qui ne doit **jamais** migrer. | **Avant le premier déploiement d'une image board-service qui porte une migration Flyway de T2.** Indépendant de la bascule de T1 : peut commencer tout de suite. | [Paul] |
| **Q4** : retrait d'`INTERNAL_API_SECRET` sur le claim de Symfony | Symfony n'accepte plus sur le claim que `INTERNAL_SECRET_IDENTITY_TO_BOARD`. Test S2 inversé : modification de test autorisée, à inscrire pour le BackReviewer. Contrôle bloquant au démarrage ou au déploiement : en `prod`, le claim refuse de servir si `INTERNAL_SECRET_IDENTITY_TO_BOARD` est vide. | **Après 48 h stables du lot U14 en exploitation** (identity recréé une fois, U15) **et** après la fin de la surveillance de T1. Conditions : 0 claim `FAILED`, et empreinte du secret d'identity égale à celle de `INTERNAL_SECRET_IDENTITY_TO_BOARD`. N'est pas un prérequis de T2 ; à ne pas déployer dans la même fenêtre qu'une bascule. | [Paul] sur le principe et le moment. **Attention** : pour identity, un 401 est définitif (`FAILED`). Une erreur de secret ferait perdre **en silence** l'adhésion des invités. D'où le contrôle préalable des empreintes et l'alerte §9 (`FAILED` ≥ 1). Le repli compose `${INTERNAL_API_SECRET}` de `INVITATION_CLAIM_SECRET` ne se retire **pas** dans ce lot : changer la définition d'identity le recréerait (coupure d'environ 7 s). Ce repli est inerte dès que `INTERNAL_SECRET_IDENTITY_TO_BOARD` est défini ; il sera retiré au prochain déploiement planifié d'identity. Le déploiement en exploitation reste soumis à l'accord de l'utilisateur. |
| m3 à m6 | m3 accepté, m4 et m5 corrigés (`a54ad3d`), m6 sans action | — | Clos |

## 4. Validation de T0 + T1 contre les scénarios

### 4.1 Couverture constatée (fichiers de test qui citent le scénario)
Tous les scénarios **critiques** de T0 et T1 ont au moins un test automatisé, et la répétition les exerce de bout en bout :
- T0 (nouveaux, §7.1) : SC-BOARD-020, 021, 022, 023, 025, 028 ;
- T1 (nouveaux, §7.2) : SC-BOARD-029, 030, 032, 034 ;
- T1 (existants, rejoués) : SC-BOARD-001, 002, 003, 004, 006, 007, 009, 010, 011, 015 ; SC-TRASH-007 ; SC-IDENT-005.

| Scénario critique | Tests automatisés | e2e `@board` (2 amonts) | 2ᵉ répétition |
|---|---|---|---|
| SC-BOARD-001 | `CreateBoardIT`, `DefaultBoardContentTest`, miroir | `board-shell.spec.ts` | RB3, RB5 |
| SC-BOARD-002 | `ListMyBoardsIT`, `BoardQueryCountIT` | `board-home.spec.ts` | RB0, RB3 |
| SC-BOARD-003, 004 | `GetBoardIT`, `BoardAccessPolicyTest`, `BoardAccess404Test.php` | `board-shell`, `board-trash` | RB3 |
| SC-BOARD-006, 021 | `AccessMatrixIT`, `BoardAccessPolicyTest`, `BoardAccess404Test.php` | `board-access.spec.ts` | — |
| SC-BOARD-007, SC-TRASH-007, SC-BOARD-034 | `TrashBoardIT`, `CrossWritesCompatTest`, miroir | `board-trash.spec.ts` | RB3, RB5 (corbeille, restauration) |
| SC-BOARD-009, 010, 011, 015 | `AddMemberIT`, `InvitationEmailTest`, `MembershipRulesTest`, `RemoveMemberIT`, `CancelInvitationIT` | `board-members.spec.ts` | RB3, RB5 |
| SC-BOARD-020 | `JwtResolutionTest`, `JwtSecurityIT`, `BoardSecretsConfigTest` | (tous les e2e via identity) | RB3, RB7 |
| SC-BOARD-022 | `RoutingCompatTest` (compat) | `board-home.spec.ts` | RB2, RB4, RB7 : routage 12/12 |
| SC-BOARD-023 | `CrossWritesCompatTest` (compat), `ListMyBoardsIT` | **non** (prévu avec T2) | RB3 → RB5 → RB7 |
| SC-BOARD-025 | `NotificationOutboxIT`, `InternalNotificationsTest.php` | `board-members` (notifications) | RB4 : outbox 0 `PENDING`, 0 `FAILED` |
| SC-BOARD-028 | `LegacyClockTest`, `DateCompatibilityIT` | — | — |
| SC-BOARD-029 | `BoardQueryCountIT`, miroir | `board-home`, `board-shell` | — |
| SC-BOARD-030, SC-IDENT-005 | `ClaimInvitationsIT`, `CrossClaimCompatTest`, `ClaimFixedAddressCompatTest` (U14), `InternalInvitationControllerTest.php`, `InternalSecretPerCallerTest.php` (S1–S10), `RegistrationInvitationClaimIT` (identity) | `board-invite-signup.spec.ts` | RB0, RB3, RB5, RB7 : 7 invités, adhésions visibles dès la 1ʳᵉ lecture |
| SC-BOARD-032 | `MembershipRulesTest`, `OwnerInvariantConcurrencyIT` | `board-members.spec.ts` | `verify` V4 = 0 |

Exigences transverses tenues : L5 (0 × 5xx sur 3 commutations, identity jamais redémarré), `verify` vert ×3, intégrité des tests (`git diff 314c67a..68225f2` vide sur les tests, déjà vérifiée par le BackReviewer jusqu'à `314c67a`).

### 4.2 Écarts à la validation
1. **Matrice de traçabilité non à jour (écart à ma charge, [Paul]).** Les lignes **backend** de SC-BOARD-001 à 035, SC-TRASH-007 et SC-BOARD-021 (PHPUnit) sont encore à `à écrire`, avec « à définir par le Testeur ». Les tests existent pourtant et passent (revue U14 : board 244 unitaires et 459 IT, PHPUnit 170/170). Aucun critique n'est donc `validé` dans la matrice : le critère §11.1 point 1 n'est pas tenu à la lettre. Je les renseigne (fichier, méthode, statut) avant de déclarer T1 prêt.
2. **Suite `compat` du lot U14 jamais exécutée en CI.** `ClaimFixedAddressCompatTest`, `CrossClaimCompatTest` (modifié) et les passes 2 et 3 de `board-compat`, avec la contrainte « `StartedAt` d'identity inchangé », n'ont tourné ni en local (revue U14 : « non lancé, consigne ») ni en CI : la branche n'est pas poussée. Le comportement est prouvé à la main par la répétition, mais pas encore par le filet automatique qui protégera T2 à T5. Ce point touche SC-BOARD-022 et 030 dans leur version U14.
3. **SC-BOARD-023 sans e2e** (amonts mixtes avec création de carte) : prévu avec T2 et documenté dans la matrice. Couvert par `CrossWritesCompatTest` et par RB3 → RB5 → RB7. Non bloquant pour T1.
4. **SC-BOARD-028 et 029** sans preuve en répétition : normal, ce sont des propriétés d'intégration (horloge, nombre de requêtes). Couverts par les IT.

Aucun scénario critique de T0 + T1 n'est **sans test**. Les écarts 1 et 2 sont des écarts de **preuve**, pas de couverture.

## 5. Verdict

**T1 : prêt sous réserve** de :
- **R1 [Utilisateur]** : acceptation de E1 selon l'option (a) (§1.3) ;
- **R2 [Paul]** : matrice de traçabilité à jour pour T0 + T1 (§4.2, point 1) ;
- **R3 [Utilisateur, puis Manuel]** : branche `feat/board-t1-claim-routing` poussée, PR ouverte et CI verte, `board-compat` compris (passes 1 à 3, identity non redémarré), puis merge dans `main`.

N1, N2, m1, m2 et Q4 **ne bloquent pas** la bascule de T1.

### Prochaines étapes, dans l'ordre, jusqu'au démarrage de T2
| # | Étape | Qui | Accord utilisateur |
|---|---|---|---|
| 1 | Arbitrer E1 (recommandation : (a)) | Utilisateur | **oui** |
| 2 | Push de `feat/board-t1-claim-routing`, PR, CI verte (`board-service`, `board-security`, `board-compat` passes 1 à 3, `backend-phpunit`, e2e `@board`, `ci-gate`), merge dans `main` | Manuel | **oui** (push, merge) |
| 3 | Matrice : lignes backend T0 + T1 renseignées, critiques à `validé` si l'étape 2 est verte, importants au moins `vert` ; T1 déclaré « prêt pour bascule » | Paul | non |
| 3 bis | En parallèle, sans effet sur l'exploitation : m2 (circuit BackAli) ; tests de N1 (BackTesteur) ; rédaction de l'ordre de travail T2 (Paul), y compris le e2e de SC-BOARD-023 | BackAli, Paul | non |
| 4 | Déploiement du lot U14 en exploitation, ordre `api` → `web` → identity : coupure unique d'identity d'environ 7 s (U15), annoncée, hors heures de pointe. U8-a est dans l'image `api` (déjà dans `main`). Contrôles : URL fixe, empreintes, claim de Symfony par `web:8088`, outbox 0 `FAILED` | Manuel | **oui** |
| 5 | Bascule de T1 (§6.1) : annonce T-24 h, `verify=baseline`, commutation de `web` seule, **sondes de coupure** (§1.3), contrôles à chaud. Elle peut suivre l'étape 4 dans la même fenêtre annoncée, à condition que les contrôles de l'étape 4 soient verts ; sinon, report | Manuel, BackAli | **oui** (au moment de la lancer) |
| 6 | Surveillance de 48 h (§9) : `verify` à T+1 h, T+24 h et T+48 h ; 5xx ; outbox de board et claims d'identity | Manuel, BackAli | non (retour arrière sur seuil, compte rendu à l'utilisateur) |
| 7 | Après T+48 h stables : déploiement de N1 (recréation de `api`, annoncée) | BackAli, Manuel | **oui** (exploitation) |
| 8 | Lot N2 + m1, puis mini-répétition de T1 avec le nouveau mécanisme ; déploiement en exploitation | Manuel, BackTesteur, BackAli | **oui** (exploitation) |
| 9 | Q4 : retrait d'`INTERNAL_API_SECRET` sur le claim (§3), après 48 h stables du lot U14 | BackAli | **oui** (exploitation) |
| 10 | **2ᵉ mesure `board-facts.sql` (U11)** sur la base réelle, en lecture seule, agrégats seulement, après la surveillance de T1. Elle reflète donc les écritures de board-service. Attendu : V3, V4, V5 et V7 à 0 (board-migration.md §8) ; un écart à FA5 ou FA6 renvoie à BackAli | Manuel | **oui, au moment de la lancer** |
| 11 | Démarrage de la **bascule** de T2 seulement si : étapes 6, 8 et 10 vertes, m2 livré, N1 déployé, et répétition RB0–RB9 de T2 réussie (avec le mécanisme de rechargement). Le **développement** de T2 (tests, code) peut commencer dès l'étape 3 bis | Paul | **oui** (bascule) |

## 6. Questions à l'utilisateur
1. **E1** : acceptez-vous l'option (a), c'est-à-dire la bascule de T1 avec une micro-coupure de 1 à 3 s sans réponse (0 × 5xx), seuil inchangé pour la suite ? Ma recommandation est (a). Avec (c), il faut d'abord le lot nginx et une 3ᵉ répétition, soit plusieurs jours de retard.
2. **Push et merge** : autorisez-vous Manuel à pousser `feat/board-t1-claim-routing`, à ouvrir la PR et à la fusionner dans `main` une fois la CI verte ?
3. **Fenêtre d'exploitation** : souhaitez-vous le déploiement du lot U14 (coupure d'identity d'environ 7 s) et la bascule de T1 dans la **même** fenêtre annoncée, ou dans deux fenêtres distinctes ? Ma recommandation est la même fenêtre, avec une bascule conditionnée aux contrôles verts de l'étape 4. Quelle date ?

Pour information, sans arbitrage attendu maintenant : N1 (e-mails dans les journaux de Symfony) existe déjà en exploitation. Je le planifie avant T2 (étape 7). Dites-le si vous voulez l'avancer avant la bascule de T1.
