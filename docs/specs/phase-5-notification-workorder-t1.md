# Ordre de travail — Phase 5, tranche T1 de notification-service (lecture et marquage)

```
Fonctionnalité : notification-service, tranche T1 (5 routes ^/api/notifications(/.*)?$ ; commande --notification.verify ; aucune route push ni interne)
Spec : notifications-push.md (SC-NOTIF-001, 004 à 007) ; cadrage phase-5-notification-cadrage.md (§1.6 EN1–EN4, §5, §6 R-N1–R-N10, §7 T1, §8.4 V-N1–V-N5, §12 SC-NOTIF-020 à 023, 029, 030)
Architecture : backend-hexagonal.md §12 (N-ADR-1 à 10, N-ADR-11 = T1) ; notification-migration.md (§1.3, §3, §5)
Contrat : docs/contracts/openapi/notification-service.yaml (x-tranches.T1 publiée le 16/12/2026)
CI : docs/ci/requests/notification-t1.md (passes T1 de notification-compat) — Manuel
Service(s) : notification-service seul ; Symfony, board, attachment, nginx, compose, front : aucun changement
Branche : feat/notification-t1 (depuis origin/main edeff1b), push après chaque commit, PR vers main, pas de fusion
1. BackTesteur  — §3 : tests rouges, commit « test(notification): tranche T1 », push, PR
2. BackCodeur   — §4 : vert sans toucher aux tests, commit « feat(notification): tranche T1 », push
3. BackReviewer — §5 : docs/reviews/2026-12-16-notification-t1.md ; boucle Codeur ↔ Reviewer (3 au plus)
4. BackAli      — recette (§7) ; Manuel (CI T1, pile de miroir, répétition) et FrontPierre (e2e @notif) hors de ce circuit
```
Auteur : BackAli, 16/12/2026. Modèles : [ordre de travail T0](phase-5-notification-workorder-t0.md), [T1 d'attachment](phase-4-attachment-workorder-t1.md). Ce fichier suffit à chaque agent : lisez-le en entier, puis les documents cités.

## 1. Décisions appliquées
- **D-NOTIF-7 = a** : EN1 à EN4 corrigés (200/204 pour toute notification à soi, corbeille jamais lue, **même** 404 `Ressource introuvable.` pour inexistante, d'un autre ou id non canonique). EN9, EN10, EN11, N-DV-6, N-DV-9, N-DV-10 **confirmés** (divergences voulues). En T1 s'appliquent : EN1, EN2, EN3, EN4, N-DV-8, N-DV-10. Chacune est listée nommément dans `INTENTIONAL_DIVERGENCES` des tests miroir.
- La PR #54 (correctif Symfony d'EN1/EN2) n'est **pas** fusionnée : le miroir compare au Symfony de `main` (EN1, EN2 présents). Si #54 est fusionnée plus tard, les cas EN1/EN2 deviennent égaux : le miroir doit l'accepter (comparaison « Symfony = attendu OU divergence listée », §3.2).
- D-NOTIF-8 à 10 décidées : `verify` (V-N1 à V-N5) est livrée en T1 ; mesures N1–N7, répétition et bascule sont **hors** de ce circuit (Manuel, accords de l'utilisateur).
- Routage nginx de T1 déjà sur `main` (`NOTIFICATION_T1_UPSTREAM`) : **ni nginx ni compose** ne sont touchés.

## 2. Interdits et propriété
- Brief commun de Paul : aucun `.env`, aucune action sur les piles `taskora`, `taskora-e2e`, ni sur une pile non créée par soi ; piles jetables `-p taskora-notif-t1-<usage>` détruites par `down -v` ; **verrou Docker partagé** (`/private/tmp/claude-501/s/063802662890/scratchpad/docker-build.lock`) pour tout build avec Testcontainers, toute image, toute pile.
- `services/notification-service/src/test/**` : BackTesteur seul. **Aucun test existant modifié** (T0 compris). Si un test de T0 devient faux par construction : arrêt et demande écrite (fichier, méthode, motif) dans le rapport, pas de modification.
- Squelettes de production (signatures, corps `throw new UnsupportedOperationException("BackCodeur")`) : BackTesteur les crée ; BackCodeur les remplit. Reste de `src/main/**` et `pom.xml` (ajouts) : BackCodeur. Seuils JaCoCo, Surefire/Failsafe, profils : intouchables.
- `SecurityConfig.java` : toute modification est relue ligne à ligne par BackReviewer (N-ADR-9, exclusion `n1`).
- Docs (`docs/contracts`, `docs/architecture`, `docs/ci/requests/notification-t1.md`) : BackAli. `decisions.md`, `traceability.md`, `backend.md` : personne ici.

## 3. Scénarios et tests (BackTesteur)
Chaque scénario a au moins un test dont le `@DisplayName` commence par son identifiant. Tests IT : Testcontainers MariaDB avec le schéma `taskora` et l'init réelle (supports existants `NotificationDatabase`, `NotificationContextTestBase`), JWT RS256 signés par une paire **générée** par le test (aucune clé réelle). Les ids de chemin et les données sont synthétiques (`@exemple.test`).

### 3.1 Classes proposées (noms indicatifs)
| Scénario | Classe(s) | Points obligatoires |
|---|---|---|
| SC-NOTIF-001 (critique) | `NotificationListIT` | 45 notifications de Bob dont 5 non lues + celles de Carla : `unread=5`, 40 items, aucune de Carla ; ordre `createdAt DESC, id DESC` avec ex aequo à la seconde (N-DV-8) ; représentation = `NotificationView` (acteur supprimé → `actor:null`, sans tableau → `boardId/boardTitle:null`, tableau dans la corbeille → titre visible) ; liste vide `{unread:0, items:[]}` ; schéma du contrat (`additionalProperties:false`) |
| SC-NOTIF-004, 022 (critique pour l'IDOR) | `NotificationMarkingIT`, `NotificationAccessMatrixIT` | sienne avec carte, **sans carte** (`board_invite`, `member_joined`, `member_removed`), carte **dans la corbeille** → 200 `read:true` (deux fois : idempotent) et 204 ; Carla, inexistant, `abc`, `0`, `-1`, `06`, ` 6`, `2147483648`, `99999999999` → **même** 404 `{"error":"Ressource introuvable."}` (statut, corps, `Content-Type`, `Cache-Control`) ; la ligne de Carla inchangée ; aucune 500 ; une ligne supprimée puis marquée → 404 |
| SC-NOTIF-005 | `NotificationMarkingIT` | 12 non lues de Bob, 3 de Carla : `{unread:0}`, celles de Carla intactes ; corps quelconque ou JSON invalide ignoré (200) |
| SC-NOTIF-006 (volet back) | `NotificationListIT` | une notification insérée par un autre écrivain (SQL direct, comme Symfony) est comptée au `unread-count` suivant (aucun cache, R-N5) ; titre de tableau renommé visible à la requête suivante |
| SC-NOTIF-007 | `NotificationListIT` | `member_removed` sans tableau → `boardId:null` ; suppression du tableau (cascade, compte root) → notification absente |
| SC-NOTIF-023 (important) | `NotificationQueryCountIT` | `unread-count` = **1** requête SQL, liste = **2** (aucun N+1), mesurés côté serveur (ex. `Questions` de la session ou proxy de `DataSource` de test) ; 500 non lues : réponse correcte ; 404 d'un autre et inexistant : même nombre de requêtes |
| Authentification et routes | `NotificationAuthIT` | 401 Lexik identique à board-service (absent, `Basic`, `Bearer ` vide, mauvaise signature, expiré, compte supprimé) avec `WWW-Authenticate: Bearer`, **avant** le contrôle de l'id ; ordre des contrôles du contrat (405 et chemin inconnu avant l'authentification) ; chemin inconnu sous `/api/notifications` → 404 `Ressource introuvable.` (N-DV-10) ; jeton émis par Symfony (Lexik) et par identity acceptés |
| SC-NOTIF-030 (important) | `VerifyCommandIT` (JVM enfant, support `ChildJvm`), `VerifyCommandRunnerTest` | base synthétique avec chaque écart V-N1 à V-N5 ; `baseline` puis `check` : 0 sans hausse, **2** après ajout d'un écart (chacun des 5), **1** base injoignable, fichier d'état absent, mode inconnu ; sortie = nombres seulement (aucune adresse, aucun endpoint, aucun message) ; **aucune écriture** (empreinte des tables avant/après, session en lecture seule) |
| SC-NOTIF-017 (volet T1) | `LogHygieneWebIT` | jeton, texte de message, e-mail, titre absents des journaux `INFO` après le parcours complet des 5 routes |
| SC-NOTIF-018 | `ArchitectureTest` (existant, inchangé) + `ArchitectureT1Test` (nouveau) | contrôleurs → `application.port.in` seulement ; aucun JDBC hors `adapter.out.persistence` ; la règle existante « cryptographie confinée » impose de charger la clé publique JWT (`KeyFactory`, `X509EncodedKeySpec`) dans `..config..` |
| SC-NOTIF-021 (critique) | `T1MirrorCompatibilityTest`, `MirrorScopeTest` (`@Tag("compat")`) | voir §3.2 |
| SC-NOTIF-029 (critique, volet code) | `CrossWritersCompatTest` (`@Tag("compat")`) | marquée lue / supprimée par notification-service → relue par Symfony à l'identique, et l'inverse ; `read-all` de l'un vu par l'autre (la répétition RB4–RB6 reste à Manuel) |
| SC-NOTIF-020 (critique) | `NotificationRoutingT1CompatTest` (`@Tag("compat")`, passe « T1 basculée ») | les 5 routes (dont `/api/notifications/abc/read`) portent `X-Taskora-Backend: notification` ; `/api/notificationsX`, `/api/push`, `/api/push/devices/abc`, routes de board, d'attachment et d'identity : amont inchangé ; `POST /internal/notifications` : 404 sur l'écoute 80. Passes 1 et 3 : `NotificationRoutingCompatTest` existant |

### 3.2 Miroir (SC-NOTIF-021)
- Corpus semé sur la pile jetable : comptes, tableaux, cartes et membres **par l'API Symfony** (`/api/auth/register`, tableaux, ajout de membre qui crée un vrai `board_invite`) ; puis notifications synthétiques par **JDBC root** de la pile jetable (`-Dcompat.db.url`, `-Dcompat.db.user`, mot de passe lu dans la variable d'environnement `COMPAT_DB_ROOT_PASSWORD`, jamais journalisé) : 45 pour Bob dont 5 non lues, ex aequo à la seconde, chacun des 7 types, sans tableau, sans acteur, tableau dans la corbeille, carte dans la corbeille, heure ambiguë d'octobre et heure d'été.
- Chaque requête est jouée **sur une copie identique** des données pour Symfony puis pour notification-service (les marquages et suppressions modifient l'état : semer deux jeux jumeaux, ou rejouer après réinitialisation), même en-tête `Host`, mêmes jetons.
- Comparaison : statut ; arbre JSON du corps ; `Content-Type`, `Cache-Control`, `WWW-Authenticate`, présence d'`Allow`. Exclus : `Date`, `Server`, `X-Powered-By`, `X-Taskora-Backend`, `Vary`, `Content-Length`, `X-Robots-Tag`. Ex aequo : ensembles égaux, ordre de notification-service = `created_at DESC, id DESC`.
- `INTENTIONAL_DIVERGENCES` : EN1, EN2, EN3, EN4, N-DV-8, N-DV-10, chacune avec sa référence. Règle : pour un cas rattaché à une divergence, Symfony doit donner **soit** la réponse de `main` décrite par la divergence, **soit** la réponse corrigée (PR #54) ; notification-service doit donner la valeur du contrat. `MirrorScopeTest` échoue si un cas n'est ni comparé ni rattaché à une divergence nommée.
- Méthodes : `HEAD /api/notifications`, `GET /api/notifications/read-all`, `GET /api/notifications/5`, `OPTIONS` ; 405 de Symfony reproduit (corps et en-têtes) ; tout écart non prévu est **signalé à BackAli**, jamais absorbé.
- Rouge attendu avant le code (notification-service répond 404 partout). Exécution : pile jetable `-p taskora-notif-t1-compat` (méthode de `notification-compat.yml`), sous le verrou.

Sortie de l'étape 1 : `./mvnw -B -ntp -pl notification-service -am verify` compile ; seuls les tests de T1 échouent ; T0 vert. Commit `test(notification): tranche T1`, push, PR ouverte (« tests rouges, code à venir »). Rapport : classes, nombre de tests par scénario, SHA du commit des tests.

## 4. Code (BackCodeur)
1. **Sécurité** : filtre JWT, point d'entrée et extracteur **copiés** de board-service (`adapter.in.web.security`, 401 Lexik aligné TK-1, B-ADR-2), mention d'origine ; vérificateur Nimbus dans `adapter.out.security` ; chargement de la clé publique PEM (`JWT_PUBLIC_KEY_PATH`) dans `config` (règle ArchUnit existante). Utilisateur courant = compte de `taskora.user` lu par colonnes permises. `SecurityConfig` : `/api/notifications/**` authentifié, reste `denyAll` ; `n1` reste la seule exclusion Sonar.
2. **Cas d'utilisation** `application.port.in` : `ListNotificationsQuery`, `CountUnreadQuery`, `MarkReadUseCase`, `MarkAllReadUseCase`, `DeleteNotificationUseCase` ; ports de sortie `NotificationQueryPort`, `NotificationCommandPort` ; adaptateurs `Jdbc*` avec **exactement** les requêtes de N-ADR-2 point 2. Aucune lecture de la corbeille ni de `board_member`.
3. **Web** : contrôleur des 5 routes, `PathIdConverter` (`[1-9][0-9]{0,9}` et ≤ 2 147 483 647, sinon 404 `Ressource introuvable.`), `ApiErrorHandler` (404, 405 parité Symfony, 5xx `Erreur interne du serveur.`), ordre des contrôles du contrat (N-ADR-11).
4. **`--notification.verify=baseline|check`** : N-ADR-11 point 4 (modèle A-ATT-15).
5. Vert : `./mvnw -B -ntp -pl notification-service -am verify` complet (Spotless, Checkstyle, Checker Framework, JaCoCo, `rewrite:dryRun` sans changement) **sous le verrou** ; puis les classes `compat` de T1 sur une pile jetable `-p taskora-notif-t1-compat` (passes 1 à 3 de `docs/ci/requests/notification-t1.md`), trace dans le rapport, pile détruite. Commit `feat(notification): tranche T1`, push.

## 5. Revue (BackReviewer)
Rapport `docs/reviews/2026-12-16-notification-t1.md` : intégrité (`git diff <sha-tests>..HEAD -- services/notification-service/src/test` vide ; aucun test de T0 modifié depuis `origin/main`) ; outils (Sonar, Checker Framework, Spotless, OpenRewrite, Checkstyle) ; N-ADR-2 (requêtes exactes, aucune corbeille, aucun cache), IDOR (même 404, même nombre de requêtes), ordre des contrôles, `SecurityConfig` ligne à ligne, journaux (R-N9), `verify` en lecture seule et sorties numériques ; conformité au contrat. Classement bloquant / majeur / mineur.

## 6. Cas limites
Ids non canoniques et hors 32 bits ; notification supprimée entre deux requêtes ; `read-all` sans notification ; 0 et 40+ notifications ; acteur supprimé ; tableau purgé (cascade) ; carte dans la corbeille ; heure ambiguë d'octobre (`+01:00`) ; jeton d'un compte supprimé ; écriture concurrente par Symfony (deux écrivains, R-N5).

## 7. Critères de sortie (recette BackAli)
1. SC-NOTIF-001, 004, 005, 006 (back), 007, 017 (T1), 018, 022, 023, 030 verts en CI ; SC-NOTIF-020, 021, 029 (volet code) verts sur pile jetable locale (trace) puis en CI quand Manuel aura ajouté les passes T1.
2. CI verte sur la PR ; aucun test de T0 modifié ; aucun test ignoré.
3. Revue sans bloquant ; intégrité prouvée depuis le commit des tests.
4. Hors circuit (portes de bascule, cadrage §7.1) : passes CI T1 (Manuel), mesures N1–N7, e2e `@notif` (FrontPierre), répétition RB0–RB9, latence SC-NOTIF-023 sur pile (Manuel), go de l'utilisateur.

## 8. Décisions proposées à Paul
- **D-NOTIF-T1-1** : ids non canoniques (`06`, ` 6`) → 404 (famille EN4) alors que Symfony sert la notification. Proposition : oui (même règle qu'attachment DV-12 ; le front n'envoie que des ids canoniques).
- **D-NOTIF-T1-2** : les passes `compat` de T1 en CI (demande à Manuel) sont une condition de bascule, pas de fusion de cette PR. Proposition : oui (comme T0, trace locale sur pile jetable).
