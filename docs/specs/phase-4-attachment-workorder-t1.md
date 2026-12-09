# Ordre de travail — Phase 4, tranche T1 d'attachment-service (diffusion et lecture)

```
Fonctionnalité : attachment-service, tranche T1 (GET|HEAD /uploads/{clé}, GET /api/attachments/{id}/content ; commande verify ; aucune écriture)
Spec : docs/specs/attachments.md (SC-ATTACH-006, 007, 009, 015, 017), présent document (SC-ATTACH-034 à 043), phase-4-attachment-workorder-t0.md (SC-ATTACH-018 à 033, socle), decisions.md (D-ATT-1, 2, 3, 5, 9 décidées ; valeurs par défaut de T0 du 09/12)
Architecture : docs/architecture/attachment-migration.md (§1 AF1–AF31 et §1.6, §5 R-ATT1–R-ATT10, §6 ligne T1, §7.1, §8, §9, §11), backend-hexagonal.md §11 (A-ATT-1 à A-ATT-12)
Contrats : docs/contracts/openapi/attachment-service.yaml (x-tranches.T1 « listée » : deliverUpload, deliverUploadHead, getAttachmentContent ; à détailler par BackAli après le miroir, étape 0)
CI : docs/ci/requests/backend.md (attachment-service, attachment-compat : passes T1), docs/ci/requests/frontend.md (e2e @attachment, si retenu) — Manuel
Service(s) : attachment-service ; Symfony : aucun changement attendu ; frontend : aucune page modifiée, e2e de lecture seulement
Branche : feat/attachment-t1 depuis main (9ed2c0a ou plus récent), aucun push sans accord de l'utilisateur
0. BackAli       — §2 : miroir exploratoire, contrat T1 détaillé, choix d'architecture (diffusion, flux), oracle complété, demandes CI
1. BackTesteur   — §3 : tests rouges (commit test(attachment): tranche T1)
2. BackCodeur    — §4 : vert sans toucher aux tests (commit feat(attachment): tranche T1)
3. BackReviewer  — §6 ; boucle Codeur ↔ Reviewer (3 boucles au plus, puis remontée à BackAli)
4. Manuel        — §5 : passes T1 d'attachment-compat, mesure de latence sur pile jetable ; dès l'étape 1
5. FrontPierre   — §7 : e2e de lecture sur les deux amonts (FrontTesteur → FrontReviewer)
6. BackAli       — recette (§9), puis Paul — validation ; mesures M1–M12, répétition et bascule plus tard, portes §1
```
Auteur : Paul, 09/12/2026 ; décisions du 09/12 appliquées le même jour (§11 bis). Modèles : [ordre de travail T0](phase-4-attachment-workorder-t0.md), [T0–T1 de board](phase-3-board-workorder-t0-t1.md). Le détail des classes de test (§3) est une **proposition** : BackAli peut renommer ou regrouper, à condition que chaque scénario garde au moins un test dont le titre commence par son identifiant. Ce fichier suffit à chaque agent : lisez-le en entier, puis les documents référencés.

## 0. Bilan
- **Acquis de T0** (PR #31, fusionnée le 09/12/2026 ; P1-T0 validée) : `KeyPattern` et route `/uploads` (O1, O2), `DeliveryRules`, `ContentDisposition`, `DownloadName` (règle pure), `AttachmentView`, adaptateurs `S3ObjectStorage` et `LocalObjectStorage` (dont `deliveryFor`, `Range`, présignature), politique d'accès SQL (A-ATT-6), compte MariaDB, configuration, `storage-check`, marqueur de routage, emplacements nginx T1 déclarés vers `api:80` (`location ^~ /uploads/` et `^/api/attachments/[^/]+/content$`, variable `$upstream_attachment_t1`).
- **Reste pour T1** : contrôleurs des 3 opérations ; authentification JWT et accès de `/content` ; requête du nom de téléchargement ; flux ; traduction des erreurs (HTML hors `/api`, JSON sur `/api`) ; commande `--attachment.verify` (§8.3 d'attachment-migration.md, V-ATT1 à V-ATT5) nécessaire à la bascule ; miroir T1 ; mineurs de revue reportés à T1 (A-ATT-12 point 3 : 1 cause des erreurs du stockage, 6 `S2699`, 7 temps borné de `PhpUrlPath`).
- **Hors T1** : listes, téléversements, renommage, suppression (T2) ; aperçus (T3) ; endpoints internes (T4) ; aucune écriture en base ni dans le stockage.

## 1. Prérequis et portes

Le **développement** (étapes 0 à 5) peut commencer tout de suite : aucune décision ouverte ne le bloque (valeurs par défaut de parité, decisions.md du 09/12) ; aucun effet sur l'exploitation (profil `attachment` non activé, `ATTACHMENT_T1_UPSTREAM=api:80`).

| Porte | Condition | Qui | Accord de l'utilisateur |
|---|---|---|---|
| P1-T1 — fin du circuit de développement | Étapes 1 à 5 vertes en local ; `./mvnw -B verify` complet vert dans le conteneur ; revues sans bloquant ; intégrité des tests prouvée | Paul | non |
| P2-T1 — CI | CI verte sur la PR : `attachment-service`, `attachment-security`, `attachment-quality`, `attachment-compat` (passes T1, deux pilotes), jobs de board et d'identity inchangés | Manuel, Paul | push et PR : **oui** |
| P3-T1 — avant la répétition | **D-ATT-4** et **D-ATT-10** tranchées ; **Q1, Q2, Q3** répondues ; **P3-T0** faite (service déployé non routé dans la pile `taskora`, `storage-check` vert contre le stockage réel) ; mesures **M1–M12** faites et consignées (§1.3) ; environnement cible confirmé (question Q7/D5 du plan de déploiement du 09/12) ; selon D-ATT-4 = a : T5 de board basculée et 48 h stables | Manuel, BackAli, Paul | décisions, déploiement et chaque mesure : **oui** |
| P4-T1 — avant la bascule | Répétition RB0–RB9 de T1 réussie (§8) ; critères du §9 tenus ; matrice à jour | Paul | — |
| P5-T1 — bascule | Annonce T-24 h ; `--attachment.verify=baseline` ; `taskora-upstream set ATTACHMENT_T1_UPSTREAM=attachment:8080` seul | Manuel | **oui**, au moment de la lancer |

Une seule migration en surveillance à la fois (D-ATT-4 = a, recommandé) : aucune bascule de T1 d'attachment pendant les 48 h d'une tranche de board, et réciproquement.

### 1.1 Propriété des fichiers
| Chemin | Propriétaire | Remarque |
|---|---|---|
| `services/attachment-service/src/test/**` | BackTesteur uniquement (hook `protect-tests.sh`) | ajouts seulement, sauf un commit (a) `test(attachment): gardes de contrat ouvertes à T1`, autorisé par Paul, limité aux gardes que la publication de T1 rend fausses par construction, et le mineur 6 (`S2699`) d'A-ATT-12, chacun listé dans le message de commit |
| Signatures nouvelles dans `services/attachment-service/src/main/java/**` | BackTesteur crée (squelettes) ; BackCodeur implémente | |
| Reste de `services/attachment-service/src/main/**`, `pom.xml` (ajouts seulement) | BackCodeur | seuils et profils intouchables |
| Oracle PHP (`services/attachment-service/src/test/resources/php-oracle/**`) | BackTesteur | entrées **ajoutées** seulement (A-ATT, §12 d'attachment-migration.md), jamais retirées |
| `docker-compose*.yml`, `docker/mariadb/**`, `frontend/nginx.conf`, `frontend/docker/**`, `.github/**` | Manuel | emplacements T1 déjà présents : modification seulement si un test le révèle |
| `frontend/e2e/**` | FrontTesteur | aucun fichier de `frontend/src/**` |
| `docs/contracts/**`, `docs/architecture/**` (hors §11 d'attachment-migration.md), `docs/ci/requests/backend.md` | BackAli | |
| `docs/specs/**` (dont `traceability.md`, `decisions.md`, `attachments.md`) | Paul | |
| `docs/reviews/**` | BackReviewer, FrontReviewer, BackAli (recette), Paul (validation) | |
| `services/board-service/**`, `backend/**`, `docs/specs/phase-3-*` | **personne en T1** | T5 de board en cours dans une autre branche |

### 1.2 Interdits
- Ne jamais lire, afficher ni commiter `.env` ou `backend/.env` ; clés AWS citées par leur nom seulement.
- **Ne jamais interroger ni modifier la base `taskora`**, le bucket ou le volume `uploads` réels, ni les conteneurs des piles `taskora` et `taskora-e2e`, hors mesures M1–M12 et P3-T0 **avec l'accord explicite de l'utilisateur donné au moment de les lancer**. Tests : Testcontainers (MariaDB, `adobe/s3mock`), piles jetables `-p taskora-att-t1-<usage>`, données synthétiques `@exemple.test`, supprimées à la fin.
- **Docker — règle impérative** (machine très chargée, disque presque plein) : verrou partagé `/private/tmp/claude-501/s/063802662890/scratchpad/docker-build.lock`, `timeout 20 docker version` avant toute commande lourde, arrêt et signalement s'il échoue (même bloc que l'ordre de travail T5 de board, §1.2) ; espace disque vérifié avant toute construction ; nettoyage de ses propres ressources.
- Oracle PHP : conteneur jetable de l'image `api`, `--network none`, `--read-only`, sans variable ni base (§12.1 d'attachment-migration.md).
- Aucune écriture en base ni dans le stockage en T1 (hors objets de test). Aucun DDL sur `taskora`. Aucun appel réseau dans une transaction.
- Pas de push, pas de merge, pas d'action en exploitation sans accord de l'utilisateur.

### 1.3 Mesures M1–M12 : prérequis de la répétition de T1
Requêtes et méthode : attachment-migration.md §9.2 et §9.3. **Qui** : Manuel seulement. **Quand** : avant RB0 de T1, chaque mesure **avec l'accord explicite de l'utilisateur au moment de la lancer** (un accord antérieur ou général ne suffit pas, comme U11). Session `READ ONLY`, sortie en nombres seulement, recopiée dans un tableau « Résultats » d'attachment-migration.md. Les requêtes SQL sont d'abord jouées **à blanc** sur une base jetable (migrations Doctrine réelles).

| Mesure | Objet | Pourquoi elle compte pour T1 | Nécessité |
|---|---|---|---|
| M1 | volumes, tailles, max, vides, > 100 Mio, miniatures, aperçus, commentaires, sans auteur | taille maximale servie en flux par `/content` (SC-ATTACH-040) ; `Content-Length` = taille en base | requise |
| M2 | objets du stockage, taille totale, orphelins | référence du comptage de la répétition ; volume diffusé sans ligne en base (nom = `basename`) | requise |
| M3 | formats de clé (anciennes, nouvelles, hors motif) | une clé hors motif est un 404 des deux côtés : à chiffrer avant la bascule, pas à découvrir après | **bloquante** |
| M4 | familles (image, pdf, bureautique, média, bin) | part de `inline` contre `attachment`, poids des requêtes `Range` (média) | requise |
| M5 | longueurs et caractères des noms, types MIME | `Content-Disposition` (repli ASCII, `filename*`), AF31 | requise |
| M6 | invariants (miniatures et aperçus partagés, couvertures) | `downloadName` choisit une ligne arbitraire si une clé est partagée (C-AF17) : le miroir doit le savoir | **bloquante** |
| M7 | pièces jointes de ressources archivées ou dans la corbeille | `/uploads` les sert sans contrôle (public), `/content` répond 404 : volume concerné | requise |
| M8 | contenus riches qui référencent `/uploads/` | part du trafic `/uploads` sans ligne en base | utile |
| M9 | transferts Trello en attente | Symfony écrit encore des objets pendant T1 : ils doivent être servis immédiatement (R-ATT6) | requise |
| M10 | répartition par mois | préfixes `AAAA/MM` anciens (droits de dossiers en local, M11) | utile |
| M11 | propriétaire, groupe, mode des dossiers du volume `uploads` (pilote `local` seulement) | attachment-service (non root, `10003`) doit **lire** tout fichier écrit par `api` ; un refus = 404 ou 500 sur `/uploads` | **bloquante si Q1 = local** |
| M12 | latence actuelle de `/uploads/` (p50, p95) d'après le journal d'accès de `web` | référence de SC-ATTACH-043 | **bloquante** |

## 2. Étape 0 — BackAli (avant l'étape 1)
1. **Miroir exploratoire** (pile jetable, deux pilotes, sous le verrou) : figer les réponses exactes de Symfony pour le corpus du §3 (statuts, corps, **tous** les en-têtes, HTML des 404 et 500 hors `/api`, `HEAD`, `?download=` avec `1`, `true`, `on`, `yes`, `0`, vide, `Range` simple, multiple, invalide, hors limites, `If-Modified-Since`, méthodes autres que `GET`/`HEAD`). Les comportements constatés sont écrits dans le contrat avant les tests.
2. **Contrat T1** dans `attachment-service.yaml` : `deliverUpload`, `deliverUploadHead`, `getAttachmentContent` (statut `x-tranches.T1` → publié) ; en-têtes exacts par pilote ; `x-compat`, `x-divergence` selon les décisions (D-ATT-7 et AF31 à défaut : parité) ; **E1/U8-a** : SC-ATTACH-009 et 017 attendent **404** `Ressource introuvable.`, pas 403 (C-spec du §1.6). Publication annoncée à FrontPierre.
3. **Choix d'architecture** (sous-section T1 de backend-hexagonal.md §11) : flux sans tampon complet (mémoire indépendante de la taille), arrêt propre sur coupure du client, délai de lecture du stockage, réponse quand le stockage échoue **après** l'envoi des en-têtes (connexion coupée, pas de 500 tardif), requête unique du nom de téléchargement (`storage_key = :k OR preview_key = :k OR thumb_key = :k`, aucun cache), erreurs HTML hors `/api` ; commande `verify`.
4. **Oracle PHP** : ajouter des entrées si le miroir révèle des cas (jamais en retirer).
5. **Demandes CI** : passes T1 d'`attachment-compat` (§5), mesure de latence (SC-ATTACH-043), e2e de lecture si FrontPierre les retient.
6. **Liste des commits de tests autorisés** pour BackReviewer.

## 3. Scénarios de T1 et tests (BackTesteur)
Scénarios repris d'[attachments.md](attachments.md), avec les surcharges : **SC-ATTACH-009** (non-membre → **404** `Ressource introuvable.`, E1/U8-a) ; **SC-ATTACH-017** (volet T1 : `/api/attachments/{id}/content` seulement ; non-membre → **404**, indiscernable d'une pièce jointe inexistante ; les autres routes en T2 et T3) ; **SC-ATTACH-006** (S3 : en-têtes exacts du miroir, y compris `Cache-Control` et l'expiration de 60 min) ; **SC-ATTACH-007** (corpus U et O2 de l'oracle : 404 **HTML**, aucune lecture du stockage) ; **SC-ATTACH-015** (comportement E5 conservé si D-ATT-11 = a ; aucune liste de clés exposée). Nouveaux scénarios :

### SC-ATTACH-034 — Diffusion avec le pilote local (critique)
Étant donné le pilote `local` et des objets écrits par Symfony (`api`) dans le volume `uploads` : image, PDF, MP4, CSV, ancienne clé d'image, miniature, aperçu
Quand on demande `GET` et `HEAD /uploads/<clé>`, avec et sans `?download=1`, avec `Range: bytes=0-99`, `bytes=-100`, plusieurs plages, une plage invalide ou hors limites, et `If-Modified-Since`
Alors statut, corps et en-têtes identiques à Symfony (`BinaryFileResponse`) : 200 ou 206 ou 416 selon le miroir, `Content-Type` forcé pour les types affichables et `application/octet-stream` sinon, `Content-Disposition` (`inline`/`attachment`, repli ASCII, `filename*`), `Cache-Control: max-age=2592000, private`, `Last-Modified`, `Accept-Ranges: bytes`, `X-Content-Type-Options: nosniff` ; objet absent → 404 HTML
Limites : fichier de 100 Mio lu en flux ; fichier créé par `api` dans un dossier `AAAA/MM` qu'il a créé (droits de M11) ; lien symbolique dans le volume → jamais suivi hors de la racine
Validation : intégration (`LocalDeliveryIT`), compatibilité (`T1MirrorCompatibilityTest`, pilote local) [back] — Acceptation : égalité stricte hors en-têtes listés (`Date`, `Server`)

### SC-ATTACH-035 — Nom de téléchargement servi (important)
Étant donné des lignes `attachment` avec original, miniature et aperçu, une clé demandée en casse différente de la clé en base, une miniature partagée par deux lignes (C-AF17), une clé sans ligne, et une pièce jointe renommée `a/b.pdf`
Quand on demande `/uploads/<clé>` pour chacune
Alors le nom utilisé dans `Content-Disposition` (et dans la réponse S3 présignée) est celui de Symfony : original → `name`, aperçu → `<nom sans extension>.pdf`, miniature → `<nom sans extension>.webp`, sinon `basename(clé)` ; clé de casse différente → branche « miniature » comme Symfony (collation) ; ligne partagée : nom de l'une des lignes, le miroir n'exige que l'appartenance à l'ensemble ; nom contenant `/` ou `\` → **500 HTML** (parité AF31 conservée en T1 : D-ATT-7 = a corrige le renommage en T2, pas la diffusion des noms déjà en base)
Validation : intégration (`DownloadNameQueryIT`), compatibilité [back] — Acceptation : égalité, ou divergence listée

### SC-ATTACH-036 — Routage de T1 (critique)
Étant donné la pile complète avec `ATTACHMENT_ROUTING_MARKER=on` et `BOARD_ROUTING_MARKER=on`
Quand `ATTACHMENT_T1_UPSTREAM` vaut `api:80`, puis `attachment:8080`, puis de nouveau `api:80` (par `taskora-upstream set`, sans recréer `web`)
Alors `GET|HEAD /uploads/<clé>` et `GET /api/attachments/{id}/content` suivent l'amont de T1 ; **restent sur Symfony** : `GET|POST /api/cards/{id}/attachments`, `PATCH|DELETE /api/attachments/{id}`, `GET /api/attachments/{id}/preview`, `POST /api/uploads`, `/api/boards/{id}/trello-files/**` ; les routes de board (T1–T5) et d'identity gardent leur amont ; `nosniff` et la CSP de `/uploads/` sont toujours posés par nginx ; `/uploads/` vide, `/uploads//…`, `%2F`, `%0A` final suivent l'emplacement `^~ /uploads/` ; valeur hors liste fermée refusée sans rechargement
Validation : compatibilité (`AttachmentRoutingCompatTest#t1Routes`, `#t1NeighboursStaySymfony`, `#boardAndIdentityUnchanged`) [back, exécuté par Manuel] — Acceptation : 100 % des requêtes sur l'amont attendu

### SC-ATTACH-037 — Miroir de T1 (critique)
Étant donné la même base et le même stockage pour Symfony et attachment-service, pilote `s3` (émulateur) puis `local`
Quand le corpus du §2 point 1 est joué contre les deux amonts
Alors statut, corps et en-têtes sont identiques ; pour une redirection S3, l'URL présignée est comparée **sans** sa signature ni sa date (hôte, chemin, `response-content-disposition`, `response-content-type`, `X-Amz-Expires=3600`) ; seules les divergences décidées (D-ATT-7, D-ATT-11 selon les décisions) sont exclues, chacune citée
Validation : compatibilité (`T1MirrorCompatibilityTest`, `MirrorScopeTest`) [back] — Acceptation : 0 écart non listé

### SC-ATTACH-038 — Fichiers des autres écrivains servis immédiatement (critique)
Étant donné attachment-service servant T1 et, pendant le test, Symfony qui ajoute, renomme et supprime une pièce jointe (T2 encore sur Symfony), board-service qui crée une pièce jointe de commentaire (T4 de board) et Symfony qui transfère un fichier Trello
Quand on demande `/uploads/<clé>` et `/content` **juste après** chaque écriture
Alors l'objet ajouté est servi, le nouveau nom apparaît dans `Content-Disposition`, la pièce jointe supprimée donne 404 sur `/content` ; aucun cache entre deux requêtes (R-ATT6)
Validation : compatibilité (`CrossWritersReadCompatTest`) [back] — Acceptation : aucune réponse périmée

### SC-ATTACH-039 — Accès de `/content` : jeton, corbeille, archives, identifiants (critique)
Étant donné Alice membre, Eve non-membre ; une pièce jointe sur une carte archivée, sur une carte, une liste ou un tableau dans la corbeille ; un jeton émis par identity-service et un par Symfony ; un jeton expiré, absent, mal signé
Quand chacun appelle `GET /api/attachments/{id}/content`, y compris avec `id` = `abc`, `0`, `-1`, `99999999999`
Alors carte archivée → 200 ; corbeille (après le contrôle d'appartenance) → 404 `Cet élément est dans la corbeille.` ; Eve → 404 `Ressource introuvable.` identique (statut, corps, en-têtes) à une pièce jointe inexistante ; jeton invalide → 401 au format Lexik avec `WWW-Authenticate: Bearer` ; identifiant non numérique (`abc`) → **404** `Ressource introuvable.` (D-ATT-7 = a, E12 ; divergence décidée, `x-divergence` au contrat, exclue du miroir) ; `0`, `-1`, `99999999999` → 404 `Ressource introuvable.` ; aucune lecture du stockage sur un refus
Validation : sécurité (matrice générée depuis le contrat, `T1AccessMatrixIT`), API [back] — Acceptation : 0 accès indu ; IDOR impossible

### SC-ATTACH-040 — Flux, coupures et charge (important)
Étant donné un objet de 100 Mio (S3 et local) et 20 téléchargements simultanés
Quand les clients lisent jusqu'au bout, puis coupent la connexion au milieu
Alors octets identiques à l'original ; mémoire du processus bornée et indépendante de la taille (pic consigné, sous `mem_limit` 1 Gio) ; une coupure du client libère le flux du stockage sans journal `ERROR` ni 5xx compté ; `Content-Length` = `attachment.size` en base (parité AF19), y compris quand l'objet a une autre taille (constat consigné)
Validation : intégration (`ContentStreamingIT`, `@Tag("volume")`) [back] — Acceptation : aucune fuite de connexion ni de fil après le test

### SC-ATTACH-041 — Pannes du stockage (important)
Étant donné S3 qui refuse (403), expire, ou répond 5xx, et un objet local absent
Quand on demande `/content` et `/uploads/<clé>`
Alors `/content` : objet absent (S3 `NoSuchKey`/404 grâce à `s3:ListBucket`, Q3 ; local absent) → **404** `Ressource introuvable.` (D-ATT-7 = a, divergence décidée et citée) ; S3 qui refuse (403), expire ou répond 5xx → 500 `Erreur interne du serveur.` (parité) ; `/uploads` en S3 : 302 sans contrôle d'existence (parité AF18) ; journaux : opération, nombre de clés et code d'erreur seulement (mineur 1 d'A-ATT-12), jamais l'URL signée ; le service reste sain (santé verte, aucun redémarrage)
Validation : intégration (WireMock ou émulateur en panne, `StorageFailureIT`), sécurité (`LogHygieneIT` étendu au chemin web) [back] — Acceptation : réponses conformes, 0 valeur sentinelle dans les journaux

### SC-ATTACH-042 — Retour arrière de T1 sans effet (critique)
Étant donné T1 basculée sur une pile de recette, des téléchargements en cours (fichier de 100 Mio) et des sondes à 10 requêtes/s sur `/uploads/` et `/content`
Quand `ATTACHMENT_T1_UPSTREAM` repasse à `api:80`, puis revient à `attachment:8080`
Alors commutation ≤ 5 s ; coupure dans le seuil en vigueur de board (board-migration.md §5.2) ; 0 × 5xx ; les téléchargements en cours finissent sur l'ancien amont ; aucune donnée à recopier ; `web` ni recréé ni redémarré ; `verify=check` vert
Validation : répétition (§8) [Manuel, BackAli] — Acceptation : compte rendu chiffré

### SC-ATTACH-043 — Latence de `/uploads/` (important)
Étant donné une pile jetable, 1 000 requêtes `/uploads/<clé>` sur un jeu de 200 clés, pilote de Q1
Quand on mesure p50 et p95 côté nginx pour chacun des deux amonts
Alors les deux valeurs sont consignées à côté de M12 ; cible d'attachments.md §5 : p95 < 50 ms ; critère décidé (D-T1-1 = b) : **bloquant** pour la bascule seulement si le p95 d'attachment-service dépasse celui de Symfony de plus de 20 ms sur la même pile ; sinon suivi
Validation : mesure CI ou pile jetable [Manuel] — Acceptation : rapport chiffré

### 3.1 Classes proposées
| Scénario(s) | Classe(s) proposée(s) | Type | Points obligatoires |
|---|---|---|---|
| SC-ATTACH-006 | `S3DeliveryIT`, `T1MirrorCompatibilityTest` | intégration, compatibilité | 302 et 301 (avec `AWS_S3_PUBLIC_URL`) ; `?download=1` ; accents ; en-têtes exacts |
| SC-ATTACH-007 | `UploadPathSecurityIT` (paramétré par O1/O2) | sécurité | 404 HTML sur tout le corpus ; aucun appel au stockage (stockage enregistreur) |
| SC-ATTACH-009 | `ContentIT` | API, intégration | CSV, JSON, texte, EML ; octets identiques ; en-têtes ; 404 non-membre |
| SC-ATTACH-015 | `UploadPublicAccessIT` | sécurité | servi sans jeton ; aucun listage (`/uploads/`, `/uploads/2026/`, `/uploads/2026/11/`) → 404 ; entropie déjà prouvée en T0 (SC-ATTACH-021) |
| SC-ATTACH-017 (T1) | `T1AccessMatrixIT` | sécurité | voir SC-ATTACH-039 |
| SC-ATTACH-034 à 041 | voir chaque scénario | | |
| SC-ATTACH-028 (T1) | `LogHygieneIT` (nouvelles méthodes) | sécurité | chemin web : aucune clé, aucun nom, aucune signature en `INFO` ; journal d'accès du service désactivé ou sans chemin |
| `verify` | `VerifyCommandIT` | intégration | V-ATT1 à V-ATT5 en nombres ; `baseline` puis `check` ; code 0/1/2 comme board ; aucune écriture |
| Non-régression | suites T0 | — | vertes sans modification (hors commit (a)) |

Sortie attendue : `./mvnw -B verify` compile et échoue sur les seuls tests de T1. Rapport : classes, nombre de tests par scénario, commit de référence `<sha-test-attachment-t1>`.

## 4. Étape 2 — BackCodeur (commit `feat(attachment): tranche T1`)
1. Contrôleurs `GET|HEAD /uploads/{key}` (sans authentification, garde `KeyPattern` avant tout accès) et `GET /api/attachments/{id}/content` (JWT, politique d'accès A-ATT-6) ; hexagonal (ArchUnit vert).
2. Nom de téléchargement par une requête paramétrée, sans cache ; diffusion par `ObjectStoragePort#deliveryFor` ; flux par blocs, mémoire bornée.
3. Erreurs : HTML hors `/api` (404, 500), JSON `{"error":…}` sur `/api`, 5xx → `Erreur interne du serveur.` ; journal sans valeur (mineur 1).
4. Commande `--attachment.verify=baseline|check` (lecture seule).
5. Mineur 7 d'A-ATT-12 (expression de `PhpUrlPath` en temps borné).
- Vert attendu : `./mvnw -B verify` complet dans le conteneur, `rewrite:dryRun` sans changement.

## 5. Manuel — CI et mesures (dès le commit de l'étape 1)
1. **Routage T1** : déjà déclaré ; vérifier par `AttachmentRoutingCompatTest#t1Routes` ; `proxy_read_timeout 60s` de `/uploads/` à revoir avec BackAli si SC-ATTACH-040 l'exige (téléchargement de 100 Mio en local).
2. **`attachment-compat`** — passes T1 : passe 1 tout sur Symfony ; passe 2 T1 → `attachment:8080` ; passe 3 retour de T1 ; chacune avec le pilote `local` **et** l'émulateur S3 (A-ATT-12 point 2 : tests dans le conteneur `docker/compat-runner`) ; garde « tests T1 réellement exécutés » ; contrôle de fuite (clés, noms, signatures absents des lignes `INFO` d'`attachment`).
3. **Mesure de latence** SC-ATTACH-043 sur pile jetable, sous le verrou.
4. **Mesures M1–M12** (§1.3) : préparer les commandes, les jouer à blanc sur une base jetable, puis attendre l'accord de l'utilisateur **pour chacune**, au moment de la lancer.

## 6. Étape 3 — BackReviewer (rapport `docs/reviews/<date>-attachment-t1.md`)
1. Intégrité : `git diff <sha-test-attachment-t1>..HEAD -- services/attachment-service/src/test` vide, sauf commits autorisés ; aucun test de T0 modifié ; aucun `@Disabled`, `assume*`, seuil abaissé.
2. Outils habituels (SonarLint/SonarQube, Checker Framework, Spotless, OpenRewrite, Checkstyle).
3. Contrôles ciblés : garde `KeyPattern` avant toute lecture ; aucune lecture du stockage sur un refus d'accès ; aucun cache ; flux sans tampon complet ; aucune URL signée ni clé en `INFO` ; en-têtes de sécurité de nginx non dupliqués de façon contradictoire ; aucune écriture en base ni dans le stockage.
4. Classement bloquant / majeur / mineur.

## 7. Frontend (FrontPierre → FrontTesteur → FrontReviewer)
Aucune page modifiée. e2e de lecture `@attachment` (nouveau fichier `frontend/e2e/attachment-read.spec.ts`), joués sur les deux amonts de T1 (marqueur `X-Taskora-Backend`) : image de couverture et miniature affichées, PDF ouvert dans la visionneuse, CSV et texte dans les visionneuses (`/content`), téléchargement avec `?download=1` (nom proposé par le navigateur), image du texte riche affichée. Données créées par l'API (Symfony) dans une pile jetable. Si FrontPierre juge ces parcours déjà couverts par les e2e existants, il le dit avec la liste des tests.

## 8. Répétition RB0–RB9 de T1 (plus tard, porte P3-T1)
Procédure de board-migration.md §7, pile neuve `-p taskora-att-rehearsal`, pilote de Q1 (émulateur S3 si Q1 = `s3`, volume neuf si `local`), données synthétiques téléversées par l'API Symfony. **RB1** : `--attachment.storage-check`, `--attachment.verify=baseline`. **RB2/RB7** : `taskora-upstream set ATTACHMENT_T1_UPSTREAM=attachment:8080` seul, marqueur. **RB3** : e2e de lecture, corpus du miroir, téléchargement de 100 Mio. **RB4** : retour `api:80` pendant un téléchargement (SC-ATTACH-042). **RB5** : Symfony téléverse, renomme, supprime ; lecture croisée. **RB6** : `verify=check`. **RB8** : journaux `attachment`, `api`, `web` : 0 clé, nom, signature, secret en `INFO` ; 0 × 5xx. Compte rendu : `docs/reviews/<date>-attachment-t1-rollback-rehearsal.md` (nombres uniquement).

## 9. Critères de sortie de T1
1. Critiques `validé` : SC-ATTACH-006, 017 (volet T1), 034, 036, 037, 038, 039, 042.
2. Importants au moins `vert` : SC-ATTACH-007, 009, 015, 035, 040, 041, 043 ; SC-ATTACH-028 (volet T1).
3. Non-régression T0 verte, sans test modifié (hors commit (a)).
4. Miroir T1 vert en CI, deux pilotes ; divergences limitées aux décisions.
5. Revues sans bloquant ; intégrité des tests prouvée ; matrice à jour.
6. Portes P3-T1 à P5-T1 (décisions, mesures, répétition).

## 10. Exigences non fonctionnelles
- Performance : SC-ATTACH-043 ; une requête SQL par diffusion ; mémoire bornée en flux (SC-ATTACH-040).
- Sécurité : `/uploads` public (E5) mais motif strict ; aucune lecture hors racine ; moindre privilège (clé AWS distincte, D-ATT-5) ; journaux propres.
- Fiabilité : service sain même si le stockage tombe ; retour arrière en secondes.
- Accessibilité : inchangée.

## 11. Décisions et questions ouvertes qui concernent T1
Recommandation de Paul pour chacune. **Mise à jour du 09/12** : voir §11 bis, les recommandations sont retenues. « Moment » = dernière étape avant laquelle la réponse est nécessaire.

| Réf. | Question | Options | Effet sur T1 | Moment | Recommandation |
|---|---|---|---|---|---|
| D-ATT-4 | Calendrier des bascules d'attachment-service | a. après T5 de board basculée et ses 48 h (une seule migration en surveillance) ; b. bascule de T1 dès T1 vert, en parallèle de board ; c. T1 bis (liste `GET` en T1, `map` par méthode) | fixe la date de la répétition et de la bascule, pas le développement | P3-T1 | **a** : la pile locale est fragile (disque, redémarrage du 08/12) ; T1 est la tranche la plus visible (toutes les images) |
| D-ATT-6 | E3 : renommer ou supprimer la pièce jointe d'un autre → 400 | a. 400 ; b. 403, message inchangé | **aucun** (T2) | avant les tests de T2 | **b** (cohérent avec E2 de board) |
| D-ATT-7 *(non citée dans la demande, mais elle touche T1)* | Corrections d'entrée et d'erreur | a. tout corriger ; b. parité ; c. au cas par cas | T1 : `/content` sur objet S3 absent (500 → 404 ?), identifiant non numérique (E12 → 404), AF31 (nom avec `/` → 500 HTML sur `/uploads`) | avant les tests de T1 (défaut appliqué : parité) | **a** pour E12 et `/content` absent (404) ; AF31 : corriger le renommage en T2 (retirer `/` et `\`), et en T1 répondre comme Symfony pour les noms déjà en base (mesure M5) |
| D-ATT-8 | Message du 502 de l'aperçu | a. `Erreur interne du serveur.` ; b. message de la spec | **aucun** (T3) | avant les tests de T3 | **b** si le front l'affiche tel quel (FrontPierre à consulter), sinon a |
| D-ATT-10 | Mesures et Trello | a. §9.2 et §9.3 par Manuel, accord au moment de lancer, avant la répétition de T1 ; Symfony reste écrivain Trello ; b. autre calendrier | **bloquante** pour la répétition (M3, M6, M11, M12) | P3-T1 | **a** |
| D-ATT-11 | E5 (`/uploads` public) et E6 (`/api/uploads` sans tableau) | a. conservés en phase 4 ; b. traités maintenant | **direct** : SC-ATTACH-015 ; b changerait toutes les URL d'images du front | avant les tests de T1 (défaut : a) | **a** (compatibilité ; à revoir avec la gateway) |
| D-ATT-12 | Orphelins | a. conservés, mesurés (M2), échecs en `WARN` ; b. nettoyage planifié après T4 | aucun (T1 ne supprime rien) ; M2 sert de référence | après M2 | **a** en phase 4 |
| Q1 | Pilote de stockage en exploitation : `s3` ou `local` ? Si `s3` : AWS ou compatible (`AWS_S3_ENDPOINT` renseigné) ? | — | choisit le chemin critique (SC-ATTACH-006 ou 034), la pile de répétition et la nécessité de M11 | P3-T1 (idéalement avant P3-T0) | répondre par oui/non, sans valeur secrète |
| Q2 | `AWS_S3_PUBLIC_URL` renseignée ? | — | 301 public (`max-age=86400`) ou 302 présigné | P3-T1 | idem |
| Q3 | Droits IAM de la clé ; clé distincte pour attachment-service (décidée par D-ATT-5) | — | sans `s3:ListBucket`, un objet absent donne 403 au lieu de 404 : `/content` répond 500 dans les deux cas (parité), mais les journaux et `verify` ne distinguent plus « absent » d'« interdit » | P3-T0 | clé distincte limitée au préfixe : `GetObject`, `PutObject`, `DeleteObject`, plus `ListBucket` restreint au préfixe |
| Q-T0-1 | Type MIME des bureautiques (Tika : `application/x-tika-ooxml`, JSON `text/plain`, MP4 `video/quicktime`) | a. accepter ; b. affiner par l'extension finale quand Tika rend un type générique | **aucun** : `/content` répond toujours `application/octet-stream`, `/uploads` choisit le type par l'extension de la clé ; le type stocké compte à partir de T2 | avant les tests de T2 | **b** |
| Q-T0-2 | Heure ambiguë d'octobre (`02:30` du changement d'heure) : oracle `+01:00`, SC-BOARD-028 `+02:00` | a. aligner les deux services sur le comportement mesuré ; b. laisser l'écart | **aucun** en T1 (aucune date servie ; `Last-Modified` vient du fichier, en GMT) ; T2 (`createdAt`) et board (déjà en service pour T1) | avant les tests de T2 ; mesure demandée à BackAli dans l'ordre T5 de board (§2 point 5) | **a**, après mesure |
| D-T1-1 (nouvelle) | Critère de latence de T1 (SC-ATTACH-043) | a. suivi seulement (comme U5) ; b. bloquant si p95 d'attachment-service > p95 de Symfony + 20 ms sur la même pile ; c. bloquant au-delà de 50 ms | répétition et bascule | P4-T1 | **b** (protège l'affichage des images sans exiger une cible jamais mesurée) |

## 11 bis. Décisions retenues le 09/12/2026 (decisions.md, section « 2026-12-09 : board T5 et attachment T1 »)
| Réf. | Retenu | Effet sur T1 |
|---|---|---|
| D-ATT-4 | a | répétition et bascule de T1 après T5 de board basculée et ses 48 h ; le développement n'est pas bloqué |
| D-ATT-7 | a | `/content` : objet S3 absent → 404 `Ressource introuvable.` (au lieu de 500), objet local absent → 404 `Ressource introuvable.` (au lieu de `{"error":"Erreur"}`), identifiant non numérique → 404 `Ressource introuvable.` ; chacun `x-divergence` au contrat et exclu nommément du miroir. AF31 (nom avec `/` sur `/uploads`) : parité en T1, correction du renommage en T2. Refus S3 (403), délai, 5xx : 500 inchangé |
| D-ATT-10 | a | M1–M12 par Manuel avant la répétition, accord explicite **pour chaque mesure** au moment de la lancer ; en T1 de développement : préparation et jeu à blanc sur base jetable seulement |
| D-ATT-11 | a | SC-ATTACH-015 : `/uploads` reste public, aucun listage |
| D-ATT-12 | a | orphelins conservés et mesurés (M2) ; `verify` les compte, n'en supprime aucun |
| D-T1-1 | b | SC-ATTACH-043 bloquant seulement si p95 attachment-service > p95 Symfony + 20 ms, même pile |
| Q-T0-1 | b | affiner le type MIME par l'extension finale quand Tika rend un type générique (`application/x-tika-ooxml`, `application/x-tika-msoffice`, `application/zip`, `text/plain` pour `.json`, `video/quicktime` pour `.mp4`, `application/octet-stream`) ; sans effet sur les réponses de T1 (`/content` = `application/octet-stream`, `/uploads` = type par l'extension) ; **livrable en T1** dans `TikaContentTypeDetector` (ou une règle pure du domaine) avec tests unitaires ; si un test de T0 fige l'ancien comportement (option a), sa mise à jour entre dans le commit (a), listée nommément |
| Q3 | clé distincte limitée au préfixe, avec `s3:ListBucket` ; **à créer par l'utilisateur** | aucune clé d'exploitation en T1 : tests sur émulateur seulement |
| Q1, Q2 | **ouvertes** | les deux pilotes (`s3`, `local`) et les deux modes S3 (302 présigné, 301 avec `AWS_S3_PUBLIC_URL`) sont livrés et testés ; rien n'est activé en exploitation |

