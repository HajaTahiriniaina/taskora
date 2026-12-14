# Ordre de travail — Phase 3, tranche T4 (commentaires et mentions)

```
Fonctionnalité : board-service, tranche T4 (commentaires, mentions, fichiers postés dans un commentaire)
Spec : docs/specs/phase-3-board-service.md (§2.1 ligne T4, §2.4, §4.3, §5.3, §6.2 E2 E11, §7.5 SC-COMMENT-013 à 023), comments-mentions.md (SC-COMMENT-001 à 012), activity.md, attachments.md (frontière), decisions.md (E2, E11, E12, E22, U8-a, U10, U13)
Contrats : docs/contracts/openapi/board-service.yaml (T4 à publier par BackAli, étape 0 ; aujourd'hui seulement listé dans x-tranches), docs/contracts/openapi/symfony.internal.yaml (/internal/storage/inspect, déjà publié ; /internal/notifications, type card_comment)
Architecture : docs/architecture/backend-hexagonal.md §10 (B-ADR-1, 4, 6, 7, 8, 11, 15), docs/architecture/board-migration.md §3 (BOARD_GRANT_COMMENT_FILES), §4 (R1–R10), §5.1 ligne T4, §5.2 (routes T4), §6 (RB T4), §7 (RB0–RB9)
CI : docs/ci/requests/backend.md (board-compat, passes T4 ; durée), docs/ci/requests/frontend.md (frontend-e2e-board, configuration C4) — Manuel
Service(s) : board-service (services/board-service) ; backend Symfony : /internal/storage/inspect (nouveau) ; frontend : une correction de comportement (§7.1) et e2e @board T4
Branche : feat/board-t4 depuis main (8711dfc), aucun push sans accord de l'utilisateur
0. BackAli       — §2 : contrat T4, messages exacts, choix d'architecture, oracle PHP, demandes CI ; vérifie §1
1. BackTesteur   — §3 : tests rouges, Java et PHPUnit (commit test(board): tranche T4)
2. BackCodeur    — §4 : vert sans toucher aux tests (commit feat(board): tranche T4)
3. BackReviewer  — §6 ; boucle Codeur ↔ Reviewer (3 boucles au plus, puis remontée à BackAli)
4. Manuel        — §5 : passes T4 de board-compat (et durée), configuration C4 de frontend-e2e-board, routage, grant ; dès l'étape 1
5. FrontPierre   — §7 : correction du compositeur (FrontTesteur → FrontCodeur → FrontReviewer) et e2e @board T4, en parallèle de l'étape 1 dès le contrat publié
6. BackAli       — recette (§9), puis Paul — validation ; répétition RB0–RB9 et bascule plus tard, portes §1
```
Auteur : Paul, 08/12/2026. Modèle : [ordre de travail T3](phase-3-board-workorder-t3.md) et sa livraison (PR #27). Le détail des classes de test (§3) est une **proposition** : BackAli peut renommer ou regrouper, à condition que chaque scénario garde au moins un test dont le titre commence par son identifiant. Ce fichier suffit à chaque agent : lisez-le en entier, puis les documents référencés pour le détail.

## 0. Leçons de T3 (à appliquer avant d'écrire un attendu)
La CI de T3 a révélé 5 tests **faux** et aucun défaut de code. Les cinq venaient d'un attendu écrit de mémoire au lieu d'être mesuré sur le vrai PHP. Pour T4 :
1. **R5** : `activity.data` (`attachment {name}`) est écrit par le type `json` de Doctrine : non-ASCII en `\uXXXX` minuscules, `/` → `\/`. Un attendu en octets se lit dans l'oracle ou dans une ligne écrite par Symfony, jamais en clair.
2. **`trim` de PHP** : espace, `\t`, `\n`, `\r`, `\0`, `\x0B` seulement ; il **garde U+00A0** (et `&nbsp;` décodé). Concerne `requireString('content')`, `RichText::clean`, le texte brut de la notification et le nom des fichiers. En revanche, la regex `^\x{1F4CE}\s*` est compilée avec `/u` : son `\s` peut couvrir des espaces Unicode — **mesurer** avec l'oracle.
3. **Limite 431 de FrankenPHP** (et de Tomcat) vers 24 Ko porte sur la **ligne de requête et les en-têtes**, pas sur le corps : un commentaire de 150 000 points de code passe en corps JSON ; aucune sonde ne met de gros contenu dans l'URL.
4. **Recherche `q` de Symfony** : elle ne regarde pas la checklist, ni les commentaires (point 6).
5. **Sonar S2259** : ne pas déréférencer le résultat d'une méthode `@Nullable` après un test de nullité sur un **autre** appel ; capturer la valeur dans une variable locale, la tester, puis l'utiliser (motif corrigé en `a77c86b`).
6. Autres pièges propres à T4, à mesurer par l'oracle (§2 point 3) :
   - le texte brut de la notification remplace `</p>` et `<br>` par une espace **sur le HTML nettoyé par Symfony**, qui sérialise `<br />` (corpus `rich-text-corpus`) : `<br>` ne correspond donc jamais pour un contenu HTML ; seul un texte non HTML contenant littéralement `<br>` est touché. board-service ne doit pas calculer ce texte sur sa propre sérialisation sans reproduire cet effet ;
   - `html_entity_decode` (drapeaux par défaut de PHP 8.4 : `ENT_QUOTES | ENT_SUBSTITUTE | ENT_HTML401`), `strip_tags`, `mb_strimwidth(…, 0, 80, '…')` (largeur : caractère large = 2) ;
   - mention en texte : `mb_stripos($plain, '@'.$nom)` (casse Unicode de mbstring, préfixe : « Dan » et « Dan Martin » notifiés tous deux) ; mention par puce : regex sur le **HTML stocké** (`data-type="mention"` puis `data-id`, ou l'inverse) ;
   - fichiers : `Uploads::keyFromUrl` prend le **chemin** de l'URL, quel que soit l'hôte (un lien `https://autre-hote/uploads/<clé>` est reconnu : parité, la spec « même hôte » est inexacte) ; ordre du document ; première occurrence d'une clé gagne ; nom = `alt` (image) ou `textContent` (lien), `trim`, préfixe « 📎 » retiré, puis `?:` → `"0"` ou vide → `basename($key)` ;
   - **coupe à 50 avant le retrait des clés connues** : `array_slice($found, 0, 50)` porte sur toutes les clés trouvées, connues comprises ; 60 clés dont les 10 premières connues → 40 pièces jointes, pas 50 ;
   - « clé connue » = présente **n'importe où** dans `attachment` (toutes cartes), pas seulement sur la carte. La recherche SQL `storage_key IN (…)` suit la collation `utf8mb4_unicode_ci` (casse et espaces finaux ignorés), alors que PHP teste ensuite `isset($known[$key])` à la casse près : une clé qui ne diffère d'une clé connue que par la casse de sa partie nom provoque chez Symfony une violation de l'index unique (500). board-service la traite comme **connue** (comparaison de la collation, jamais 500) ;
   - vérifié le 08/12 : la recherche `q` de Symfony (`CardRepository`) porte sur titre, description, étiquettes et assignés, **pas** sur les commentaires : aucun attendu de recherche en T4.

## 1. Prérequis et portes

Le **développement** (étapes 0 à 5) commence tout de suite : routes T4 sur `api:80` par défaut (board-migration.md §5.2), `BOARD_GRANT_COMMENT_FILES=off` par défaut ; aucun effet sur l'exploitation.

| Porte | Condition | Qui | Accord de l'utilisateur |
|---|---|---|---|
| P1-T4 — fin du circuit de développement | Étapes 1 à 5 vertes en local ; `./mvnw -B verify` complet vert dans le conteneur (Spotless, Checkstyle, Nullness, OpenRewrite `dryRun` sans changement) ; PHPUnit vert ; revues sans bloquant ; intégrité des tests prouvée | Paul | non |
| P2-T4 — CI | CI verte sur la PR : `backend` (PHPUnit), `board-service`, `board-security`, `board-quality`, `board-compat` (passes T4), `frontend`, `frontend-e2e-board` (C0 à C4) | Manuel, Paul | push et PR : **oui** |
| P3-T4 — avant la répétition de T4 | **T2 basculée** et 48 h stables ; image `api` contenant `/internal/storage/inspect` déployée en exploitation **avant** toute bascule de T4 | Manuel, BackAli | déploiement : **oui** |
| P4-T4 — avant la bascule de T4 | Répétition RB0–RB9 de T4 réussie (§8) ; critères du §9 tenus ; matrice à jour | Paul | — |
| P5-T4 — bascule de T4 | Annonce T-24 h ; `BOARD_GRANT_COMMENT_FILES=on` appliqué (init SQL rejoué) **puis** `taskora-upstream set BOARD_T4_UPSTREAM=board:8080` | Manuel | **oui**, au moment de la lancer |

État au 08/12/2026 : T1 basculée le 07/12, T2 et T3 **non** basculées. Seul le développement est ouvert.

**État du circuit au 08/12/2026 (Paul)** : étape 0 `3408ed0` (BackAli, B-ADR-16), `e20fa6f` (FrontPierre) ; tests (a) `927ab80`, référence **`616d974`**, PHPUnit `086bf9c`, unitaires front `dfd0139`, e2e `16c6010` ; CI `dc4ad93`, `f09b3b1` (Manuel) ; code `f7692b0` (Symfony), `17c82b8`, `8aad193` (board), `372d562` (front) ; revues `885dd7e` (BackReviewer, acceptée, 1 majeur CI corrigé par `f09b3b1`, 4 mineurs) et `0005407` (FrontReviewer, acceptée, 4 mineurs).
- **Commits de test autorisés par Paul après la référence** (accord écrit ici, B10 point 10.B) : `0e75abc` — `recipientsBatchedBy500` arithmétiquement faux (1201 = 500 + 500 + 201), `deliveredBodyConforms` contraire à la livraison après commit (TB12), style OpenRewrite, 105 entrées d'oracle générées par PHP pour la couverture de `domain.model` ; `cffdc4d` — `content` comparé par arbre dans le miroir (B-ADR-7 point 4 : Symfony écrit `&#64;`/`&#61;`), voisine `POST /api/cards/comments` capturée par l'expression T2. Aucun affaiblissement (revue `885dd7e` §1).
- **Résultats locaux** : `./mvnw -B clean verify` complet vert dans le conteneur (identity 737 + 257, board 4 934 unitaires + 3 257 IT, 0 échec, 0 ignoré, JaCoCo tenu) ; `-Pquality` et `rewrite:dryRun` sans changement ; PHPUnit 245 verts ; front 130 tests, lint, prettier, `tsc -p e2e` verts, 73 tests `@board` listés sur C0–C4 ; `board-compat` rejoué sur pile jetable `taskora-t4-compat` (supprimée) : passe 1 723 tests, passes 2 à 7 vertes, aucune fuite. **Non joués** : e2e (C0–C4), à constater en CI.
- **Durées CI** (Manuel, runs de la PR #27) : `board-compat` 5,5 à 7,5 min (et non 35–45 min), estimé 8 à 12 min avec T4 ; `frontend-e2e-board` 12 min, estimé 15 à 18 min avec C4 : aucun découpage nécessaire.

**Boucle 2 (Paul, 08/12/2026, PR #30)** : fusion de `origin/main` (PR #29) en `b90b4fd` (les deux intentions gardées dans `JdbcUnitOfWork` ; plus de reprise 1452 en T4, `1d88301`, `b23bc53`). CI rouge corrigée par le circuit : `board-sonar` → interblocage `archiveCard`/création sur parcours de clé primaire (`596ca89`, index `list_id` forcé) ; `frontend-e2e-board` C4 → `POST /internal/notifications` en 500 sur 1020 (isolation par instantané de MariaDB 11.8) rejoué par Symfony (`c9bf698` test, `da95406` code) et helper e2e sans hypothèse FIFO (`54fa400`, commit de test autorisé par Paul). Revues boucle 2 acceptées (`342cfcb`, 4 mineurs ; `747f76b`, 2 mineurs). `clean verify` vert (board 4 948 + 3 257, identity 737 + 257), PHPUnit 251, e2e rejoués en local : 73/73 sur C1, C4, C3, C2, C0.

**Règle de retour arrière LIFO** : T4 revient sur Symfony **avant** T3 (si T3 est basculée), T3 avant T2. T4 ne dépend que de T2 (board-migration.md §5.1) : la configuration « T1, T2, T4 sur board, T3 sur Symfony » est **autorisée** et répétée (passe 3 de `board-compat`, §5).

### 1.1 Propriété des fichiers
| Chemin | Propriétaire | Remarque |
|---|---|---|
| `services/board-service/src/test/**`, `backend/tests/**` | BackTesteur uniquement (hook `protect-tests.sh`) | ajouts seulement, **sauf** un commit (a) `test(board): gardes de contrat ouvertes à T4`, autorisé par Paul, limité aux gardes que la publication du contrat T4 rend fausses par construction (listes d'opérations T2/T3, nombre d'opérations de la matrice, `MirrorScopeTest`, routes T4 déplacées des « voisines » vers `#t4Routes`), chacune listée dans le message de commit, sans affaiblissement |
| Signatures nouvelles dans `services/board-service/src/main/java/**` et `backend/src/**` (squelette, corps `throw new UnsupportedOperationException("BackCodeur")` / `throw new \LogicException('BackCodeur')`) | BackTesteur crée ; BackCodeur implémente | aucune signature publique changée sans l'écrire dans le rapport |
| Reste de `services/board-service/src/main/**`, `services/board-service/pom.xml` (ajout de dépendances seulement), `backend/src/**`, `backend/config/**` | BackCodeur | seuils JaCoCo, Surefire, Failsafe, profils `compat` et `quality` intouchables ; aucune migration Doctrine |
| Oracle PHP (`services/board-service/src/test/resources/php-oracle/t4-*` et son script) | BackTesteur | généré par le vrai PHP (§2, point 3) ; jamais écrit à la main |
| `docker-compose*.yml`, `docker/mariadb/**`, `frontend/nginx.conf`, `frontend/docker/**`, `.github/**` | Manuel | routes T4 et `BOARD_GRANT_COMMENT_FILES` déjà présentes : modification seulement si un test le révèle |
| `frontend/src/app/pages/board/card-modal.component.ts` (et son gabarit), `frontend/**/*.spec.ts`, `frontend/e2e/**` | FrontCodeur (source), FrontTesteur (tests) | seule dérogation à « aucun fichier de `frontend/src/**` » : §7.1 (D-T4-6) |
| `docs/contracts/**`, `docs/architecture/**`, `docs/ci/requests/backend.md` | BackAli | |
| `docs/ci/requests/frontend.md` | FrontPierre | |
| `docs/specs/**` (dont `traceability.md`) | Paul | |
| `docs/reviews/**` | BackReviewer, FrontReviewer, BackAli (recette), Paul (validation) | |

### 1.2 Interdits
- Ne jamais lire, afficher ni commiter `.env` ou `backend/.env`. Aucun secret réel dans le dépôt, les tests, les journaux ou les rapports.
- **Ne jamais interroger ni modifier la base `taskora`**, ni toucher aux conteneurs de la pile `taskora` ni d'aucun autre projet Docker (`taskora-e2e`, `scoplan-*`, `traefik`, `ubix`, `tef-prep`…). Tests : Testcontainers, ou une pile jetable au nom distinct (`-p taskora-t4-<usage>`), données synthétiques `@exemple.test`, supprimée à la fin avec ses volumes.
- **Docker — règle impérative** (incident du 07/12 : builds parallèles, Docker Desktop bloqué, pile de production coupée). Toute commande Docker lourde (build Maven avec Testcontainers, pile jetable, e2e, oracle PHP) s'exécute **sous le verrou partagé**, dans un même `bash -c` :
  ```
  L=/private/tmp/claude-501/s/063802662890/scratchpad/docker-build.lock
  until mkdir "$L" 2>/dev/null; do sleep 30; done; trap 'rmdir "$L"' EXIT
  timeout 20 docker version >/dev/null || { echo "docker ne répond pas"; exit 3; }
  # … commande docker …
  ```
  Si `timeout 20 docker version` échoue : s'arrêter et le signaler dans le rapport. Supprimer à la fin ses propres conteneurs Testcontainers et piles jetables, sans toucher aux autres. Commande Maven de référence (dans le conteneur) : `eclipse-temurin:25-jdk`, volume `taskora-m2`, `TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal`, socket Docker monté.
- Oracle PHP : conteneur jetable depuis l'image `taskora-api:latest`, `--network none`, sans variable d'environnement ni base (méthode de board-migration.md §1.1, point 2), sources de l'image contrôlées contre `backend/src` (comme `php-oracle/generate.sh`).
- board-service n'exécute **aucun DDL** sur `taskora` (R1). Aucune migration Doctrine en T4 ; aucun `doctrine:migrations:diff` (R10).
- **Aucun appel réseau dans une transaction** (B-ADR-4 §5) : l'inspection du stockage précède l'ouverture de la transaction.
- Pas de push, pas de merge, pas d'action en exploitation sans accord de l'utilisateur.

### 1.3 Comportement de Symfony (code du dépôt, fait foi pour la parité)
Sources : `backend/src/Controller/CardController.php#comment/deleteComment`, `ApiController.php#body/requireString/findForMember`, `Service/CommentAttachments.php`, `Service/Uploads.php#keyFromUrl/KEY_PATTERN`, `Service/RichText.php`, `Service/Notifier.php`, `Service/Presenter.php#comment/attachment`, `Repository/AttachmentRepository.php#namesByKey`, `Entity/{Comment,Attachment}.php`.

**`POST /api/cards/{id}/comments`** (dans l'ordre) :
1. Accès : carte inexistante ou non-membre → 404 `Ressource introuvable.` (U8-a) ; carte, liste **ou tableau** dans la corbeille → 404 `Cet élément est dans la corbeille.` (`Trash::isTrashed` remonte au tableau avant le test du tableau, `ApiController.php` l. 86). **Carte archivée : permis.** Tout membre (`owner`, `admin`, `member`).
2. `content = trim((string) content)` ; vide → 400 `Le champ "content" est obligatoire.` ; `mb_substr(…, 0, 100000)`.
3. `RichText::clean` (B-ADR-7, déjà porté en T2) ; `null` → 400 `Le commentaire est vide.`
4. `plain = trim(html_entity_decode(strip_tags(str_replace(['</p>','<br>'], ' ', $content))))`.
5. Insertion `comment (card_id, author_id, content, created_at)` (heure murale de Paris, `external_author` NULL).
6. Fichiers (`CommentAttachments::collect`) : analyse HTML5 du **contenu stocké** ; `a[href], img[src]` dans l'ordre du document ; clé = `keyFromUrl` ; première occurrence gagne ; nom (§0 point 6) ; clés connues = `SELECT … FROM attachment WHERE storage_key IN (…)` ; pour les **50 premières clés trouvées**, si inconnue et `info(key)` non nul : `attachment (card_id, uploader_id = auteur, comment_id, name, storage_key, mime_type = info.type, size = info.size, created_at)` et activité `attachment {name}` (acteur = auteur). Un `name` de plus de 255 caractères → erreur SQL (strict) → 500.
7. Notification `card_comment` : destinataires = assignés de la carte, puis créateur (`created_by`, ignoré s'il est nul), puis les membres du tableau mentionnés (puce : `data-id` d'un membre ; texte : `@Nom`) ; `Notifier` retire l'auteur et les doublons. Message `"<nom de l'auteur> a commenté « <titre de la carte> » : <mb_strimwidth(plain, 0, 80, '…')>"`. Titre du push = titre du tableau ; URL `/boards/{b}?card={c}` ; étiquette `card-{c}`.
8. 201 `{id, content, author, createdAt, attachments: [attachment…]}` (pièces jointes dans l'ordre de création).
Aucune activité pour le commentaire lui-même. Course connue : deux commentaires simultanés avec la même clé nouvelle → violation de l'index unique `storage_key` → 500.

**`DELETE /api/comments/{id}`** : `findForMember(Comment)` (inexistant ou non-membre → 404 `Ressource introuvable.` ; carte dans la corbeille → 404 `Cet élément est dans la corbeille.`) ; ni l'auteur ni un gestionnaire (`owner`, `admin`) → 400 `Vous ne pouvez supprimer que vos propres commentaires.` ; sinon suppression → cascades InnoDB : `attachment.comment_id ON DELETE CASCADE`, puis `card.cover_attachment_id` et `trello_import_file.attachment_id ON DELETE SET NULL`. 204. Aucune activité. Objets du stockage conservés (E11).

### 1.4 Décisions appliquées (priment sur le comportement de Symfony)
1. **E2 corrigé** : suppression refusée → **403** `{"error":"Vous ne pouvez supprimer que vos propres commentaires.", …}` (même texte ; format d'erreur 403 du contrat).
2. **E12** : identifiant non numérique sur une route T4 → 404 `Ressource introuvable.`
3. **U13** : corps JSON qui n'est pas un objet → 400 `JSON invalide.` ; corps vide → `{}` (parité).
4. **E22** : `content` présent, non `null` et non chaîne → 400 `Le champ "content" doit être une chaîne de caractères.`
5. **U10 / B-ADR-6** : inspection par `POST /internal/storage/inspect` (Symfony, délai 3 s) **avant** la transaction, seulement pour les clés inconnues parmi les 50 premières ; inspection impossible (réseau, 5xx, délai, corps non conforme) → 503 `Service de fichiers indisponible, réessayez.`, aucune écriture. Une seule transaction : `comment`, `attachment`, activités, outbox.
6. **Toute 500 de Symfony devient une non-5xx** (règle de SC-CARD-043) : course sur `storage_key` → la clé est retirée et la transaction rejouée (B-ADR-4) ; `name` de pièce jointe tronqué à **255 points de code** (au lieu d'une 500 SQL ; HYPOTHÈSE H1-T4).
7. **R5** : `activity.data` octet pour octet comme Doctrine (`PhpJsonEncoder`, B-ADR-15).
8. **R4** : `comment.created_at`, `attachment.created_at`, `activity.created_at` en heure murale de Paris (`LegacyClock`), la même valeur pour toutes les lignes d'un même commentaire.
9. **Notifications** : un message d'outbox `NotificationRequested` (`card_comment`) vers `/internal/notifications` (contrat T1), dans la transaction ; destinataires déjà filtrés (auteur exclu, sans doublon) dans l'ordre assignés (id croissant), créateur, mentionnés (id croissant) — Symfony n'a pas d'ordre déterminé (collections sans `OrderBy`) : le miroir compare un **ensemble** ; `CommentPosted` et `MemberMentioned` en `HELD` (spec §4.4). Le contenu du commentaire n'est **jamais** journalisé (SC-BOARD-026).
10. **Verrous** (B-ADR-4) : ordre global ; écriture d'un commentaire : verrou sur la ligne `card` ; reprise sur 1213, 1205, 1020 et 1062 de `storage_key`, 3 fois au plus ; métriques `board_tx_retry_*`.
11. **Politique d'accès avant l'analyse du corps** ; aucun appel d'inspection pour un refus.
12. **Droit `INSERT` sur `attachment` absent** (erreur 1142) → 503 du point 5, rien d'écrit, journal `ERROR` (SC-COMMENT-022). La bascule exige `BOARD_GRANT_COMMENT_FILES=on` **avant** la commutation ; au retour arrière, le droit reste accordé (sans effet : Symfony écrit avec son propre compte).

### 1.5 Hypothèses (appliquées tant que l'utilisateur ne les a pas tranchées, voir §10)
- **H1-T4 — Nom de pièce jointe trop long** : tronqué à 255 points de code (Symfony : 500).
- **H2-T4 — Mention texte et casse** : board-service reproduit la comparaison insensible à la casse de `mb_stripos` (repli de casse simple d'Unicode) ; tout écart mesuré par l'oracle va dans `T4_INTENTIONAL_DIVERGENCES` avec l'entrée du corpus.
- **H3-T4 — Hôte des URL de fichiers** : parité (tout hôte reconnu, chemin seul), comme `keyFromUrl`. La sécurité n'en dépend pas : l'objet doit exister dans **notre** stockage.

### 1.6 Divergences voulues de T4
Dans `T4MirrorCompatibilityTest.T4_INTENTIONAL_DIVERGENCES` (une entrée par cas, référence en commentaire) : E2 (403), E12, U13, E22, U10 (503 ; Symfony répondait **500** sur une erreur du stockage, `S3FileStorage.php` l. 49–59, et non « en silence »), course `storage_key` (pas de 500), **casse de clé** (clé égale à une clé connue, ou à une autre clé du même commentaire, selon la collation : ignorée, Symfony 500), H1-T4 (nom > 255 tronqué ; par extension type MIME > 120 tronqué, taille > INT ignorée), et les entrées d'oracle listées sous H2-T4 (ajouts confirmés par Paul le 08/12/2026 sur constat de BackAli). Celles de T1, T2, T3 restent inchangées. **Aucune autre exclusion** sans décision consignée dans `decisions.md`. Sérialisation HTML : comparaison par arbre (B-ADR-7 point 4), pas une divergence.

## 2. Étape 0 — BackAli (avant l'étape 1)
1. **Contrat T4** dans `board-service.yaml` : `addComment`, `deleteComment` (statut `x-tranches.T4` → publié) ; réponse 201 `CommentCreated` (`Comment` + `attachments[]`) ; messages exacts du §1.4 ; 503 ; `x-scenarios`. Vérifier que `symfony.internal.yaml#inspectStorageObjects` convient (secret, bornes, 500 → 503) et le compléter si besoin. Publication annoncée à FrontPierre.
2. **Choix d'architecture** (sous-section T4 de `backend-hexagonal.md`, en complément de B-ADR-6) : port `StorageInspectionPort` et adapter `adapter.out.symfony` (délai 3 s, aucun appel dans une transaction) ; calcul des valeurs dérivées (texte brut, mentions, fichiers) dans le **domaine**, sans cadriciel ; analyse HTML (jsoup confiné à `adapter.out.html`, derrière un port si le domaine en a besoin) ; écriture atomique ; reprise sur 1062 `storage_key` ; traitement de 1142.
3. **Oracle PHP** : script `php-oracle/t4-generate.sh` + `t4-oracle.php` (lancés par BackTesteur, sous le verrou Docker) qui exécute le vrai code de Symfony (`RichText`, `CommentAttachments` avec un stockage et un dépôt factices, l'extraction des mentions et le message du contrôleur, `Uploads::keyFromUrl`) et produit `php-oracle/t4-comments.json` : entrée → contenu nettoyé, vide ou non, texte brut, message tronqué (titre et auteur fixés), ids mentionnés par puce, membres trouvés par `@Nom` (liste de noms fournie), liste ordonnée `(clé, nom)` après la coupe à 50 (avec un jeu de clés « connues »). Corpus minimal : §0 point 6, SC-COMMENT-021, et les entrées de SC-COMMENT-002, 003, 004, 005, 012. Le test ne relance pas PHP.
4. **Demandes CI** : passes T4 de `board-compat` (§5) avec un objectif de durée ; C4 de `frontend-e2e-board` (avec FrontPierre) ; job `backend` (PHPUnit) inchangé sauf besoin.
5. **Liste des commits de tests autorisés** pour BackReviewer.

## 3. Étape 1 — BackTesteur (tests rouges, commit `test(board): tranche T4`)
Nommage `@DisplayName("SC-… — …")` ; réponses validées contre `board-service.yaml` (`OpenApiValidationFilter`) ; concurrence `@Tag("concurrency")` ; miroir `@Tag("compat")`. Symfony simulé par WireMock dans les IT. Fixture étendue **sans modifier** ce qu'utilisent T1–T3 : commentaires écrits par Symfony (HTML, texte, Markdown, auteur externe Trello), pièces jointes de commentaire (dont une couverture), carte archivée, carte dans la corbeille, tableau dans la corbeille, membres dont les noms sont préfixes l'un de l'autre et non-ASCII.

| Scénario(s) | Classe(s) proposée(s) | Type | Points obligatoires |
|---|---|---|---|
| SC-COMMENT-001, 015 | `AddCommentIT`, `CommentNotificationOutboxIT` | API, intégration | 201 et corps exact ; message d'outbox `card_comment` (destinataires exacts, ordre du contrat, texte exact à 80, URL, étiquette) ; créateur nul ignoré ; 0 assigné et créateur = auteur → aucun message ; deux commentaires simultanés → deux messages ; aucun contenu en `INFO` |
| SC-COMMENT-002, 018 | `CommentBodyIT` (paramétré) | API | messages exacts, `trim` de PHP (U+00A0 non blanc), E22, U13, corps vide ; aucune écriture ; jamais 5xx |
| SC-COMMENT-003, 004, 021 | `CommentDerivedValuesTest` (paramétré par l'oracle) | unitaire | chaque entrée de `t4-comments.json` : texte, message, mentions, fichiers identiques, ou entrée listée (§1.6) |
| SC-COMMENT-005, 006, 014 | `HtmlSanitizerCorpusTest` (nouvelles méthodes sur le chemin commentaire), `CommentSanitizerCompatTest` (`compat`) | unitaire, compatibilité | corpus partagé ; arbres équivalents ; mentions conservées dans les deux ordres d'attributs |
| SC-COMMENT-007, 013 | `CommentFilesIT` | intégration (WireMock, panne injectée) | 1 pièce jointe sur 3 (connue et absente ignorées) ; 60 clés → coupe à 50 **avant** le retrait des connues ; colonnes exactes ; activités R5 ; panne après l'écriture → rien ; inspection 5xx, délai (> 3 s), réseau, corps invalide → 503 et rien ; aucun fichier inconnu → aucun appel ; aucun verrou ni transaction pendant l'appel |
| SC-COMMENT-008, 016 | `DeleteCommentIT` | API, sécurité | 403 E2 ; auteur, admin, owner → 204 ; cascade des pièces jointes, couverture à `NULL` ; aucune activité ; suppressions simultanées → 204 + 404 |
| SC-COMMENT-009 | `DeleteCommentIT` | intégration | deux pièces jointes supprimées par cascade, aucune requête vers le stockage |
| SC-COMMENT-010 | `AddCommentIT` / lecture existante | API | auteur externe relu dans la fiche (non-régression T2) |
| SC-COMMENT-012 | `CommentBodyIT` | API | 150 000 points de code (dont emoji) → 201, troncature à 100 000 avant nettoyage, puis 200 000 octets (B-ADR-7) |
| SC-COMMENT-017 | `T4AccessMatrixIT` | sécurité | matrice générée depuis le contrat ; accès avant le corps ; aucun appel d'inspection sur un refus |
| SC-COMMENT-019 | `CommentFilesConcurrencyIT` | concurrence | 100 exécutions ; 0 × 5xx ; une pièce jointe ; `board_tx_retry_exhausted_total` = 0 |
| SC-COMMENT-020 | `T4RollbackReadCompatTest` (`compat`) | compatibilité | écritures de board-service relues par Symfony (fiche, historique) et inversement ; colonnes `attachment` identiques ligne à ligne (hors `id`, `storage_key`, dates) entre une pièce jointe de commentaire créée par Symfony et une créée par board-service |
| SC-COMMENT-022 | `CommentFilesGrantIT` | intégration | compte sans `INSERT` sur `attachment` → 503, rien ; sans fichier → 201 |
| SC-COMMENT-023 | `backend/tests/Controller/InternalStorageInspectTest.php` (PHPUnit, `RecordingFileStorage`) ; `SymfonyStorageInspectionClientIT` (WireMock) | PHPUnit, intégration | secret, bornes, `null`, aucun effet ; client : délai 3 s, en-tête secret, corps conforme |
| SC-ACTIVITY-008 (T4) | `MixedActivityCompatTest` (nouvelles méthodes) | compatibilité | `data` de `attachment` identique octet pour octet entre les deux amonts |
| `T4MirrorCompatibilityTest`, `MirrorScopeTest` | nouvelle classe (`-Dcompat.t4.enabled=true`), nouvelles méthodes | compatibilité | chaque opération T4 jouée sur les deux amonts ; divergences limitées au §1.6 (Symfony : WireMock impossible, utiliser de vrais téléversements `POST /api/uploads`) |
| SC-BOARD-022 (T4) | `RoutingCompatTest#t4Routes`, `#t4NeighboursStaySymfony` | compatibilité | 2 routes T4 → amont attendu ; `/api/cards/{id}/attachments`, `/api/attachments/**`, `/api/uploads`, `/uploads/**` toujours Symfony ; T1–T3 inchangées |
| SC-BOARD-023 (T4) | `CrossWritesCompatTest` (nouvelles méthodes) | compatibilité | commentaire posté par board-service, supprimé par Symfony, et inversement ; pièce jointe de commentaire créée par board-service puis renommée et supprimée par Symfony ; `verify` vert avant et après |
| Non-régression | suites T1–T3 | — | vertes sans modification, dont `BoardDbPrivilegesIT` (droit `INSERT` sur `attachment` seulement avec `BOARD_GRANT_COMMENT_FILES=on`), `CardDetailCompatTest`, `CardsQueryCountIT` |

Sortie attendue : `./mvnw -B verify` **compile** et échoue sur les seuls tests de T4 ; PHPUnit échoue sur le seul `InternalStorageInspectTest`. Rapport : classes, nombre de tests par scénario, commit de référence `<sha-test-board-t4>`.

## 4. Étape 2 — BackCodeur (commit `feat(board): tranche T4`)
1. Cas d'utilisation et adaptateurs des 2 routes T4, hexagonal (ArchUnit vert) ; valeurs dérivées dans le domaine.
2. Inspection hors transaction, puis transaction unique ; verrous et reprise (§1.4 point 10) ; 1142 → 503.
3. Outbox `card_comment` dans la transaction ; aucun contenu journalisé.
4. Symfony : `InternalStorageController` (ou équivalent) `POST /internal/storage/inspect`, secret `INTERNAL_SECRET_BOARD_TO_SYMFONY` (mécanisme d'`InternalCaller`), lecture seule par `FileStorage::info`, contrat `symfony.internal.yaml`.
5. Aucun DDL, aucune migration. Signaler toute migration Flyway du schéma `board`.
6. Éviter le motif Sonar S2259 (§0 point 5).
- Vert attendu : `./mvnw -B verify` complet dans le conteneur, `rewrite:dryRun` **sans changement**, PHPUnit vert. Rapport : écarts, tests jugés faux (sans les modifier), dépendances ajoutées.

## 5. Manuel — CI, routage et droit de T4 (dès le commit de l'étape 1)
1. **Routes nginx T4** : déjà présentes (`$upstream_board_t4`, `BOARD_T4_UPSTREAM`, `api:80` par défaut). Vérifier par `RoutingCompatTest#t4Routes` ; ne rien modifier si vert.
2. **Droit** : `BOARD_GRANT_COMMENT_FILES` déjà géré par l'init SQL ; vérifier que la pile de CI peut le passer à `on` pour les passes où T4 est sur board, sans recréer la base (rejeu de l'init, comme `db-init`).
3. **`board-compat`** — passes T4 : passe 1, toutes les classes `compat` avec `-Dcompat.t4.enabled=true` (tout sur Symfony) ; une passe T1–T4 → `board:8080` ; une passe « retour de T4 seule » ; une passe T1, T2, T4 sur board et T3 sur Symfony (§1, configuration autorisée) ; garde « tests T4 réellement exécutés » (`T4MirrorCompatibilityTest`, `T4RollbackReadCompatTest`, `CommentSanitizerCompatTest`). **Durée** : le job est déjà à 35–45 min pour une limite de 60. Proposer à Paul, chiffres à l'appui, une solution si T4 dépasse (par exemple : matrice de jobs parallèles par groupe de passes sur des piles distinctes, mise en cache de l'image `api`, passes 2+ limitées aux classes de routage, de miroir et de relecture) ; **aucune passe retirée** sans accord écrit de Paul. Contrôle de fuite : motif `t4-secret-` (contenus de commentaire des tests) absent des journaux `INFO`.
4. **`frontend-e2e-board`** : ajouter **C4** = T1, T2, T3, T4 `board:8080` ; ordre **C1 → C4 → C3 → C2 → C0** (proposition de FrontPierre acceptée par Paul le 08/12/2026, D-F-T4-2 : C4 → C3 = retour de T4 seule) ; durée estimée 16–18 min pour 60.
5. Commutations uniquement par `taskora-upstream set` dans la pile de CI ; contrôle du marqueur après chaque commutation.

## 6. Étape 3 — BackReviewer (rapport `docs/reviews/<date>-board-t4.md`)
1. **Intégrité des tests** : `git diff <sha-test-board-t4>..HEAD -- services/board-service/src/test backend/tests` vide, sauf commits autorisés ; aucun test de T1–T3 modifié ; aucun `@Disabled`, `assume*`, tag exclu, seuil abaissé, exclusion ; oracle régénérable à l'identique.
2. Outils : `verify` complet après `clean`, `-Pquality`, `rewrite:dryRun` (aucun changement), Sonar si disponible (dont S2259).
3. Contrôles ciblés : aucun appel réseau dans une transaction ; atomicité (comment, attachment, activity, outbox) ; reprise 1062 ; 1142 → 503 ; accès avant le corps ; valeurs dérivées identiques à l'oracle ; R5 ; R4 ; SQL paramétré (`IN (…)` construit sans concaténation de valeurs) ; aucun DDL ; `T4_INTENTIONAL_DIVERGENCES` égal au §1.6 ; journaux sans contenu de commentaire, nom de fichier ni clé en `INFO` ; Symfony : secret comparé en temps constant, aucune écriture.
4. Classement bloquant / majeur / mineur ; tout bloquant renvoie au Codeur.

## 7. Frontend (FrontPierre → FrontTesteur → FrontCodeur → FrontReviewer)
### 7.1 Correction du compositeur (D-T4-6)
Aujourd'hui `sendComment` ferme le compositeur **avant** la réponse : une erreur (400 aujourd'hui, 503 de U10 demain, « réessayez ») perd le texte saisi. Attendu : en cas d'échec de `addComment`, le compositeur est rouvert avec le contenu envoyé (le message d'erreur reste celui du toast de l'intercepteur). Aucun autre changement de page. Test unitaire (`card-modal.component.spec.ts`) d'abord, puis code. Fonctionne avec les deux amonts.
### 7.2 e2e `@board` T4
Fichiers `frontend/e2e/board-*.spec.ts`, configuration **C4** dans `frontend/e2e/support/cards.ts` (C0 à C3 inchangées). Minimum : SC-COMMENT-001 (poster, ⌘/Ctrl + Entrée), SC-COMMENT-003 (liste « @ »), SC-COMMENT-007 (image collée → pièce jointe liée au commentaire), SC-COMMENT-008 (bouton visible seulement si autorisé, suppression), SC-COMMENT-020 (volet front : écritures de C4 relues en C3, et inversement). Amont vérifié par le marqueur : T4 sur `api` en C0 à C3, sur `board` en C4.
Acceptation : `npm test`, `npm run lint`, `npx tsc -p e2e` verts en local ; e2e verts en CI ; passage local sur pile jetable `-p taskora-t4-e2e` souhaitable, sous le verrou Docker.

## 8. Répétition RB0–RB9 de T4 (plus tard, porte P3-T4)
Procédure de board-migration.md §7, pile neuve `-p taskora-rehearsal`. Spécificités : **RB2/RB7** : `BOARD_GRANT_COMMENT_FILES=on` appliqué, puis `taskora-upstream set BOARD_T4_UPSTREAM=board:8080` seul ; **RB3** : e2e `@board` C4 avec fichiers ; **RB4** : retour `api:80`, outbox `PENDING = 0`, `FAILED = 0` (messages `card_comment` livrés) ; **RB5** : Symfony relit et supprime les commentaires et pièces jointes de RB3 (SC-COMMENT-020) ; **RB6** : `verify=check` vert.

**État au 11/12/2026 (Paul)** : répétition RB0–RB9 de T4 tenue ([compte rendu](../reviews/2026-12-11-board-t2-t4-rehearsal-u9a2.md) §4), mais le rejeu de l'init SQL (variante A) fait servir 3 × 500 par board pendant sa fenêtre sans droits : **P4-T4 non déclarée franchie** ; variante B (`GRANT` seul) recommandée, à décider par l'utilisateur (G-T4-SQL) et à exercer une fois.

**État au 14/12/2026 (Paul)** : G-T4-SQL tranchée par l'utilisateur, **variante B** ; RB2 et RB7 se lisent « droit `INSERT` accordé par `GRANT` seul, puis `set` ». Exercée et RB0–RB9 de T4 rejoués sur pile neuve ([compte rendu](../reviews/2026-12-14-board-t4-grant-variante-b.md)) : **conforme, P4-T4 franchie**.

## 9. Critères de sortie de T4
1. Critiques `validé` : SC-COMMENT-001, 003, 005, 007, 008, 013, 014, 015, 017, 020, 021, 023.
2. Importants au moins `vert` : SC-COMMENT-002, 004, 009, 012, 016, 018, 019, 022 ; SC-ACTIVITY-008 (T4) ; SC-BOARD-022 et 023 (T4). Secondaires : SC-COMMENT-006, 010.
3. Non-régression T1–T3 verte, sans test modifié (hors commit (a) autorisé).
4. Miroir T4 vert en CI ; divergences limitées au §1.6.
5. e2e `@board` verts sur C0 à C4 en CI.
6. Rapports BackReviewer et FrontReviewer sans bloquant ; intégrité des tests prouvée.
7. Répétition RB0–RB9 de T4 ; portes P3-T4 à P5-T4.

## 10. Décisions à soumettre à l'utilisateur
| # | Question | Options | Défaut appliqué (HYPOTHÈSE) |
|---|---|---|---|
| D-T4-1 | Nom de pièce jointe de plus de 255 caractères (H1-T4) | a. tronquer à 255 ; b. 400 sur tout le commentaire | **a** |
| D-T4-2 | Hôte des URL de fichiers (H3-T4) | a. parité (tout hôte) ; b. hôte de l'application seulement | **a** (sécurité inchangée : l'objet doit exister dans notre stockage) |
| D-T4-3 | Droit `INSERT` sur `attachment` absent | a. 503 et journal `ERROR` ; b. créer le commentaire sans fichiers | **a** (jamais d'état partiel, cohérent avec U10) |
| D-T4-4 | Droit `INSERT` sur `attachment` après un retour arrière | a. conservé ; b. retiré | **a** (inoffensif, évite une manipulation pendant le retour arrière) |
| D-T4-5 | Mention texte `mb_stripos` (H2-T4) | a. reproduire mbstring ; b. `toLowerCase(Locale.ROOT)` et divergences listées | **a**, écarts mesurés listés |
| D-F-T4-1 | Bouton « Supprimer » d'un commentaire visible pour owner/admin (aujourd'hui l'auteur seul, alors que l'API les autorise) | a. inchangé ; b. affiché aux gestionnaires | **a** (aucun changement de page hors §7.1) |
| D-T4-6 | Compositeur rouvert avec le texte en cas d'erreur (§7.1) | a. oui ; b. non (parité stricte du front) | **a** (sans quoi le 503 « réessayez » de U10 perd le texte) |
