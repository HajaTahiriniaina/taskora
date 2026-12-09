# Ordre de travail — Phase 4, tranche T0 (socle d'attachment-service)

```
Fonctionnalité : attachment-service, tranche T0 (socle : service, schéma, compte MariaDB, stockage, fonctions pures de parité, routage par défaut sur Symfony)
Spec : docs/specs/attachments.md (SC-ATTACH-001 à 017, référence fonctionnelle), présent document (SC-ATTACH-018 à 033)
Architecture : docs/architecture/attachment-migration.md (§1 faits AF1–AF30, §3 frontière, §4 schéma, §5 R-ATT1–R-ATT10, §6 tranches, §7 routage) ; backend-hexagonal.md (§3, B-ADR-1, 4, 5, 6, 11) ; board-migration.md (§2, §3, §5.2)
Contrats : docs/contracts/openapi/attachment-service.yaml et attachment-service.internal.yaml (à publier par BackAli, étape 0) ; symfony.internal.yaml (inspect, release, thumbnail : contrat repris tel quel en T4)
CI : docs/ci/requests/backend.md (jobs attachment-service, attachment-security, attachment-quality, attachment-compat) — Manuel
Service(s) : attachment-service (services/attachment-service, nouveau) ; Symfony : aucun changement ; frontend : aucun changement
Branche : feat/attachment-t0 depuis main, aucun push sans accord de l'utilisateur
0. BackAli       — §2 : ADR A-ATT-1…, contrats, oracle PHP, demandes CI ; Manuel : avis d'infrastructure (§5) ; aucune construction
1. BackTesteur   — §3 : tests rouges (commit test(attachment): tranche T0)
2. BackCodeur    — §4 : vert sans toucher aux tests (commit feat(attachment): tranche T0)
3. BackReviewer  — §6 ; boucle Codeur ↔ Reviewer (3 boucles au plus, puis remontée à BackAli)
4. Manuel        — §5 : service compose, compte MariaDB, routage par défaut, jobs CI ; dès l'étape 1
5. BackAli       — recette (§9), puis Paul — validation
```
Auteur : Paul, 08/12/2026. **Statut (09/12/2026) : circuit de développement terminé, P1-T0 validée par Paul** (revue `docs/reviews/2026-12-08-attachment-t0.md` boucle 3 ACCEPTÉE, recette `docs/reviews/2026-12-09-attachment-t0-recette.md`, matrice `traceability.md` à jour) ; P2-T0 (CI sur la PR) et P3-T0 attendent l'accord de l'utilisateur. Statut initial : prêt à démarrer (D-ATT-1, 2, 3, 5 et 9 décidées le 08/12/2026, voir decisions.md)** ([attachment-migration.md §11](../architecture/attachment-migration.md#11-décisions-à-soumettre-à-lutilisateur)). Modèle : [ordre de travail T0–T1 de board](phase-3-board-workorder-t0-t1.md) et [T3](phase-3-board-workorder-t3.md). Le détail des classes de test (§3) est une **proposition** : BackAli peut renommer ou regrouper, à condition que chaque scénario garde au moins un test dont le titre commence par son identifiant. Ce fichier suffit à chaque agent : lisez-le en entier, puis les documents référencés pour le détail.

## 1. Prérequis et portes

T0 ne bascule **aucune** route : tous les amonts `ATTACHMENT_Tn_UPSTREAM` valent `api:80`. Elle n'a aucun effet sur l'exploitation tant que le service n'est pas démarré dans la pile `taskora` (profil compose `attachment`, non activé par défaut).

| Porte | Condition | Qui | Accord de l'utilisateur |
|---|---|---|---|
| P0-T0 — départ | D-ATT-1, D-ATT-2, D-ATT-3 (droits et schéma), D-ATT-5 (secrets, variables) et D-ATT-9 (bibliothèques) décidées et consignées dans `decisions.md` | Paul | **oui** (décisions) |
| P1-T0 — fin du circuit de développement | Étapes 1 à 4 vertes en local ; `./mvnw -B verify` complet vert (Spotless, Checkstyle, Nullness, OpenRewrite `dryRun` sans changement) ; revue sans bloquant ; intégrité des tests prouvée | Paul | non |
| P2-T0 — CI | CI verte sur la PR : `attachment-service`, `attachment-security`, `attachment-quality`, `attachment-compat` (passe T0 : oracle et routage), jobs existants de board et identity inchangés | Manuel, Paul | push et PR : **oui** |
| P3-T0 — déploiement dans la pile `taskora` | image construite, service `attachment` démarré **non routé**, `--attachment.storage-check` vert contre le stockage réel | Manuel | **oui**, au moment de le lancer (touche le stockage réel : un objet de contrôle écrit puis supprimé) |

Aucune mesure sur la base de travail n'est nécessaire en T0 ; les mesures M1–M12 (attachment-migration.md §9) sont un prérequis de la répétition de T1, avec accord explicite au moment de les lancer.

### 1.1 Propriété des fichiers
| Chemin | Propriétaire | Remarque |
|---|---|---|
| `services/attachment-service/src/test/**` | BackTesteur uniquement (hook `protect-tests.sh`) | ajouts seulement après le commit des tests |
| Signatures nouvelles dans `services/attachment-service/src/main/java/**` (squelette, corps `throw new UnsupportedOperationException("BackCodeur")`) | BackTesteur crée ; BackCodeur implémente | aucune signature publique changée sans l'écrire dans le rapport |
| Reste de `services/attachment-service/src/main/**`, `services/attachment-service/pom.xml`, module ajouté à `services/pom.xml` | BackCodeur | seuils JaCoCo, Surefire, Failsafe, profils `compat` et `quality` repris de board et intouchables |
| Oracle PHP (`services/attachment-service/src/test/resources/php-oracle/**` et son script de génération) | BackTesteur | généré par le **vrai** PHP de l'image `api` (§2 point 4) ; jamais écrit à la main |
| Corpus de fichiers de test (`src/test/resources/corpus/**`) | BackTesteur | fichiers **synthétiques** fabriqués par le test ou le script, aucun fichier réel d'utilisateur |
| `docker-compose*.yml`, `docker/mariadb/initdb.d/**`, `frontend/nginx.conf`, `frontend/docker/**`, `.github/**` | Manuel | |
| `docs/contracts/**`, `docs/architecture/**` (hors §11 d'attachment-migration.md), `docs/ci/requests/backend.md` | BackAli | |
| `docs/specs/**` (dont `traceability.md`, `decisions.md`) | Paul | |
| `docs/reviews/**` | BackReviewer (revue), BackAli (recette), Paul (validation) | |
| `services/board-service/**`, `docs/specs/phase-3-board-*` | **personne en T0** | T4 de board est en cours dans une autre branche |

### 1.2 Interdits
- Ne jamais lire, afficher ni commiter `.env` ou `backend/.env`. Aucun secret réel dans le dépôt, les tests, les journaux ou les rapports ; les clés AWS ne sont citées que par leur nom de variable.
- **Ne jamais interroger ni modifier la base `taskora`**, ni le bucket ou le volume `uploads` réels, ni les conteneurs des piles `taskora` et `taskora-e2e`, hors P3-T0 avec accord. Tests : Testcontainers (MariaDB, émulateur S3 adobe/s3mock, A-ATT-9), ou une pile jetable au nom distinct (`-p taskora-att-t0-<usage>`), données synthétiques `@exemple.test`, supprimée à la fin.
- Oracle PHP : conteneur jetable depuis l'image `api` existante, `--network none`, sans variable d'environnement ni base (méthode de board-migration.md §1.1 point 2).
- attachment-service n'exécute **aucun DDL** sur `taskora` (R1 de board). Aucune migration Doctrine, aucun `doctrine:migrations:diff`.
- Aucun appel réseau dans une transaction (B-ADR-4 point 5). En T0, aucune route métier n'est implémentée au-delà des fonctions pures et des adaptateurs.

## 2. Étape 0 — BackAli (avec l'avis de Manuel), avant les tests
1. **ADR** dans backend-hexagonal.md (nouvelle section « attachment-service », numérotation `A-ATT-n`), selon les décisions de l'utilisateur :
   - A-ATT-1 structure hexagonale (packages `com.taskora.attachment.{domain,application,adapter,config}`), pas de JPA ni de Spring Data REST (comme B-ADR-1/8), JDBC ;
   - A-ATT-2 port `ObjectStoragePort` (`put`, `exists`, `info`, `delete`, `deleteMany`, `download`, `openStream`, `deliveryFor`) et ses deux adaptateurs `S3ObjectStorage` (AWS SDK v2, `S3Presigner`) et `LocalObjectStorage` ; sémantique exacte d'AF13 et AF18 ;
   - A-ATT-3 détection du type (bibliothèque retenue d'après D-ATT-9, version épinglée après vérification sur Maven Central) ;
   - A-ATT-4 translittération des noms (équivalent d'`AsciiSlugger`) et `Content-Disposition` (équivalent de `HeaderUtils::makeDisposition`) ;
   - A-ATT-5 horloge `LegacyClock` (Paris) reprise de board ; JSON de l'historique par le même encodeur que board (R5) : réutilisation par copie ou module partagé, au choix de BackAli, justifié ;
   - A-ATT-6 politique d'accès (D-ATT-2) et requêtes exactes ; messages d'U8-a ;
   - A-ATT-7 configuration et refus de démarrer (§3, SC-ATTACH-027) ; liste des variables (noms seulement).
2. **Contrats** : `attachment-service.yaml` (8 routes publiques, `x-tranches` T1–T3, `x-compat` pour les comportements reproduits, `x-divergence` pour ceux décidés par D-ATT-6 à 8) et `attachment-service.internal.yaml` (référence à symfony.internal.yaml pour inspect, release, thumbnail : **même contrat**, seuls l'appelé et le secret changent selon D-ATT-5). Publiés avant les tests de T1 ; en T0, seules les opérations sont listées (garde de couverture du contrat).
3. **Droits MariaDB exacts** (attachment-migration.md §4.2, ajustés aux décisions) transmis à Manuel.
4. **Oracle PHP** : script lancé dans le conteneur jetable, qui produit en JSON, pour des entrées synthétiques : `Uploads::keyFromUrl`, `Uploads::delivery`, `Uploads::asciiFallback`, la clé et le nom produits par `storeLocal` **sans stockage** (partie déterministe : nom, extension, `image`, `mime`, en remplaçant l'aléa et la date par des valeurs fixes), `finfo` sur le corpus, `HeaderUtils::makeDisposition`, `Attachment::getExtension`, `isImage`, `DocumentPreview::supports`, la règle de renommage (AF11), `AttachmentRepository::downloadName` (mapping pur), `Presenter::attachment` sur des lignes synthétiques. BackAli fixe la liste ; BackTesteur écrit le script.
5. **Demandes CI** (`docs/ci/requests/backend.md`) : 4 jobs sur le modèle de board (`attachment-service` : unitaires et IT avec Testcontainers MariaDB + émulateur S3 adobe/s3mock (A-ATT-9) ; `attachment-security` ; `attachment-quality` ; `attachment-compat` : oracle et routage).
6. Vérifier la liste des faits AF1–AF30 ; toute correction est signalée à Paul (pas de modification silencieuse du cadrage).

## 3. Scénarios de T0 et tests (BackTesteur)

Les scénarios fonctionnels SC-ATTACH-001 à 017 ne sont **pas** couverts en T0 (aucune route servie) ; ils le seront par tranche (T1 : 006, 007, 009, 015, 017 en lecture ; T2 : 001–005, 011–014, 016, 017 ; T3 : 008). Avant T2, Paul corrige SC-ATTACH-002 d'après le miroir (AF16) et, après D-ATT-8, la ligne « preview » d'attachments.md §2 (AF10).

### SC-ATTACH-018 — Aucune route basculée au démarrage (critique)
Étant donné la pile jetable avec attachment-service démarré et `ATTACHMENT_ROUTING_MARKER=on`
Quand on appelle chacune des 8 routes publiques (AF6), `HEAD /uploads/<clé>`, et les trois internes par l'écoute 8088
Alors aucune réponse ne porte l'en-tête `X-Taskora-Backend: attachment` : les routes publiques et `/uploads/` sont servies par Symfony ; les trois internes reçoivent en T0 le 404 de nginx, car leurs emplacements sur l'écoute 8088 sont reportés à T4 d'attachment (A-ATT-12, commit `b133a21` ; `NginxClaimListenerStaticTest#onlyClaimIsRelayed` de board exige le seul claim sur 8088, board appelle encore Symfony par `SYMFONY_INTERNAL_URL`) (reformulé par Paul le 09/12/2026, comportement inchangé pour l'exploitation) ; `taskora-upstream show` affiche `ATTACHMENT_T1_UPSTREAM` … `ATTACHMENT_T4_UPSTREAM` = `api:80` ; les routes de board (T1–T5) et d'identity gardent leur amont
Limites : identifiant non numérique (`/api/attachments/abc/content`), chemin avec `%2F`, `/uploads/` vide ; valeur hors liste fermée (`attachment:9999`) refusée par `taskora-upstream` sans rechargement
Validation : compatibilité (`AttachmentRoutingCompatTest#t0AllOnSymfony`, `#boardAndIdentityUnchanged`) [back, exécuté par Manuel] — Acceptation : 100 % des requêtes sur l'amont attendu

### SC-ATTACH-019 — Compte MariaDB minimal (critique)
Étant donné le compte `attachment` créé par l'init de Manuel
Quand on inspecte `information_schema` et qu'on tente les opérations interdites
Alors les droits sont **exactement** ceux décidés (§4.2 d'attachment-migration.md) ; `ALTER TABLE taskora.attachment …` refusé ; `SELECT password FROM taskora.user` refusé (1143) ; `UPDATE taskora.card` refusé ; `DELETE FROM taskora.attachment` d'une couverture remet `card.cover_attachment_id` à `NULL` **sans** droit sur `card` (AF2) ; l'empreinte du schéma `taskora` (`COLUMNS` + `STATISTICS`) est identique avant et après le démarrage du service
Validation : intégration (`AttachmentDbPrivilegesIT`, `TaskoraSchemaUntouchedIT`) [back] — Acceptation : égalité stricte des listes de droits, refus prouvés

### SC-ATTACH-020 — Motif des clés identique à Symfony (critique)
Étant donné le corpus de l'oracle : clés valides (anciennes et nouvelles), URL absolues et relatives, chaînes de requête, fragments, traversées (`../`, `%2e%2e`, `..%2f`), `/uploads/2026/11/abc/x`, `/uploads/<32 hex>/.htaccess`, majuscules hexadécimales, nom de 120 et 121 caractères, octets nuls, Unicode, retour à la ligne final
Quand on applique `KeyPattern.fromUrl` et `KeyPattern.matches`
Alors le résultat est **identique** à `Uploads::keyFromUrl` pour chaque entrée (y compris `$` de PCRE qui accepte un `\n` final : comportement constaté par l'oracle, reproduit ou listé en divergence voulue par BackAli)
Validation : unitaire paramétré sur l'oracle (`KeyPatternOracleTest`), sécurité [back] — Acceptation : 0 écart non listé

### SC-ATTACH-021 — Génération de la clé et de l'extension (critique)
Étant donné les cas de l'oracle : `Rapport final.pdf` (vrai PDF), `photo.png` (HTML), `image.jpeg.exe` (vrai JPEG), `logo.svg`, `.htaccess`, `...`, nom vide, nom de 300 caractères, extension de 15 caractères, extension `P.D.F`, nom avec `/`, `\` et octet nul, nom tout en caractères non latins, nom commençant par `-_.`
Quand on calcule nom affiché, extension, drapeau `image` et clé (aléa et date fixés par le test)
Alors nom affiché (≤ 255 points de code), extension, `image` et partie lisible de la clé sont **identiques** à l'oracle ; la partie aléatoire fait 32 caractères hexadécimaux minuscules issus de 16 octets de `SecureRandom` ; le préfixe `AAAA/MM` suit l'heure de **Paris** (test au 31/12 à 23 h 30 UTC → mois suivant à Paris) ; la clé produite satisfait toujours le motif
Limites : divergence de translittération autorisée seulement si D-ATT-9 = a et listée par BackAli ; l'extension finale ne diverge **jamais**
Validation : unitaire paramétré (`StorageKeyFactoryOracleTest`), propriété (« toute clé produite satisfait le motif », 10 000 tirages) [back] — Acceptation : 0 écart non listé

### SC-ATTACH-022 — Règles de diffusion et `Content-Disposition` (critique)
Étant donné les extensions `png jpg gif webp pdf`, les 14 extensions audio/vidéo, `svg html htm js bin xlsx` et une clé sans extension ; des noms `Échéancier été.pdf`, `rapport "final".pdf`, `a;b.txt`, nom de 255 caractères, nom vide
Quand on calcule la diffusion (`inline` et type) et l'en-tête `Content-Disposition` (`inline`/`attachment`, repli ASCII, `filename*`)
Alors type, mode et en-tête sont identiques octet pour octet à `Uploads::delivery`, `Uploads::asciiFallback` et `HeaderUtils::makeDisposition` (oracle) ; `svg`, `html`, `js` sont **toujours** `attachment` + `application/octet-stream`
Validation : unitaire paramétré (`DeliveryRulesOracleTest`, `ContentDispositionOracleTest`), sécurité [back] — Acceptation : égalité stricte

### SC-ATTACH-023 — Détection du type sur le contenu (important)
Étant donné le corpus synthétique : PNG, JPEG (avec et sans EXIF), GIF, WebP, PDF, HTML, SVG, ZIP, DOCX, XLSX, ODT, MP4, MP3, texte UTF-8, CSV, JSON, EML, fichier vide, PNG tronqué (en-tête valide, `getimagesize` en échec), JPEG renommé `.png`, PDF renommé `.jpg`
Quand le détecteur Java les analyse
Alors pour **chaque** fichier, l'extension finale et le drapeau `image` sont identiques à l'oracle (`finfo` + `getimagesize`) ; le type MIME est identique pour les types affichables (images, PDF) ; les autres écarts de type sont listés (D-ATT-9)
Validation : unitaire paramétré (`ContentSniffingOracleTest`) [back] — Acceptation : 0 écart d'extension ou d'`image` ; liste d'écarts de type relue par Paul

### SC-ATTACH-024 — Adaptateurs de stockage S3 et local (critique)
Étant donné l’émulateur S3 adobe/s3mock (A-ATT-9) en Testcontainers avec un préfixe `pref/` (et `/pref/` en configuration), et un dossier local temporaire
Quand on exerce `put`, `exists`, `info`, `download`, `openStream`, `delete`, `deleteMany` (0, 1, 1 001 clés, clés absentes), `deliveryFor`
Alors S3 : objet écrit avec `ContentType`, `CacheControl: public, max-age=31536000, immutable`, `ServerSideEncryption: AES256` ; `info` absent → vide, autre erreur (droits refusés, délai) → exception, **jamais** « absent » ; `deleteMany` par lots de 1 000, objets absents ignorés, erreur partielle → exception ; diffusion : 302 vers une URL présignée de 60 min portant `response-content-disposition` et `response-content-type`, `Cache-Control: private, max-age=600` ; avec URL publique et contenu affichable : 301 `public, max-age=86400` ; adressage par chemin si un point d'accès est configuré. Local : chemins `<racine>/<clé>`, dossiers créés, absent → introuvable, diffusion 200 avec `Range` (206), `private, max-age=2592000`
Limites : objet de 100 Mo lu en flux (mémoire du test bornée) ; clé hors motif jamais transmise au stockage (garde du port)
Validation : intégration (`S3ObjectStorageIT`, `LocalObjectStorageIT`) [back] — Acceptation : toutes les assertions, aucune clé hors motif atteignant l'adaptateur

### SC-ATTACH-025 — Objets interopérables avec Symfony (critique)
Étant donné une pile jetable où Symfony et attachment-service partagent le même stockage (S3 de test, même bucket et même préfixe ; puis pilote `local`, même volume)
Quand Symfony téléverse un fichier puis attachment-service le lit, et inversement (objet écrit par l'adaptateur d'attachment-service sous une clé de son générateur)
Alors chacun lit les octets, la taille et le type de l'autre ; `/uploads/<clé>` (servi par Symfony) diffuse l'objet écrit par attachment-service avec les mêmes en-têtes ; en local, un dossier `AAAA/MM` créé par l'un est accessible en écriture par l'autre (utilisateur non root d'attachment-service)
Validation : compatibilité (`StorageInteropCompatTest`) [back, exécuté par Manuel] — Acceptation : lecture croisée réussie dans les deux sens et pour les deux pilotes

### SC-ATTACH-026 — Commande de contrôle du stockage (important)
Étant donné un stockage joignable, puis un stockage refusant l'écriture, puis injoignable
Quand on lance `java -jar attachment-service.jar --attachment.storage-check`
Alors cas normal : écriture, relecture (taille > 0), URL de diffusion avec signature masquée (`X-Amz-Signature=…`), suppression ; code 0 ; cas de panne : code 1, message sans secret ni URL signée ; l'objet de contrôle (`0000/00/<32 hex>.png`) est supprimé dans tous les cas où il a été écrit ; aucun serveur HTTP démarré
Validation : intégration (`StorageCheckCommandIT`) [back] — Acceptation : codes de sortie et sortie conformes, aucun objet restant

### SC-ATTACH-027 — Refus de démarrer sur une configuration invalide (critique)
Étant donné les configurations : `STORAGE_DRIVER=s3` sans `AWS_S3_BUCKET` ou sans `AWS_S3_REGION` ; `AWS_S3_ENDPOINT` qui n'est pas une URL absolue ; secret interne vide ou égal à un autre secret (D-ATT-5) ; `ATTACHMENT_DB_PASSWORD` vide ; pilote inconnu
Quand le service démarre
Alors refus de démarrer, message explicite sans valeur (`STORAGE_DRIVER=s3 requiert AWS_S3_BUCKET et AWS_S3_REGION.` repris tel quel) ; pilote vide ou autre que `s3` → `local` (comme `StorageFactory`) ; identifiants AWS vides → chaîne d'identifiants par défaut (aucune erreur) ; `GOTENBERG_URL` absente → `http://converter:3000`
Validation : intégration de contexte (`ConfigurationGuardIT`) [back] — Acceptation : chaque cas refusé ou accepté comme indiqué, journal sans valeur

### SC-ATTACH-028 — Journaux et secrets (critique)
Étant donné les cas de SC-ATTACH-024, 026, 027 et une erreur S3 dont le message contient l'URL signée
Quand on collecte les journaux
Alors aucun identifiant AWS, secret interne, mot de passe, signature d'URL, jeton, clé de stockage ou nom de fichier en `INFO` ; erreurs du stockage journalisées avec un nombre de clés et un code d'erreur seulement ; l'actuator n'est exposé que sur le port de gestion
Validation : sécurité (`LogHygieneIT`, garde ArchUnit « pas de `toString()` d'objet de configuration dans les journaux ») [back] — Acceptation : 0 occurrence des valeurs sentinelles injectées

### SC-ATTACH-029 — Représentation d'une pièce jointe (important)
Étant donné des lignes synthétiques : image avec et sans miniature, PDF, `.bin`, ligne de commentaire, auteur supprimé (`uploader_id` nul), nom `rapport.DOCX`, nom sans extension, ancienne clé d'image
Quand on construit la représentation JSON
Alors `{id, name, url, mime, size, image, thumbUrl, ext, commentId, uploader, createdAt}` est identique à `Presenter::attachment` (oracle) : `image` d'après l'extension de la **clé**, `ext` d'après le nom puis la clé, en minuscules, `createdAt` en ATOM avec le décalage de Paris, `uploader` nul si absent
Validation : unitaire paramétré (`AttachmentViewOracleTest`) [back] — Acceptation : égalité JSON (arbre)

### SC-ATTACH-030 — Nom de téléchargement (important)
Étant donné une ligne avec `name = archive.tar.gz`, `.htaccess`, `Rapport`, `Échéancier été.xlsx` et ses clés d'original, de miniature et d'aperçu, ainsi qu'une clé inconnue
Quand on calcule le nom de téléchargement pour chaque clé
Alors original → nom ; aperçu → `<nom sans extension>.pdf` ; miniature → `<nom sans extension>.webp` ; inconnue → dernier segment de la clé ; règles de `pathinfo(PATHINFO_FILENAME)` reproduites (oracle)
Validation : unitaire paramétré (`DownloadNameOracleTest`) [back] — Acceptation : égalité stricte

### SC-ATTACH-031 — Règle de renommage (important)
Étant donné `rapport.pdf` et les nouveaux noms `Rapport final`, `final.docx`, `  espace  `, chaîne de 300 caractères sans extension, `nom.` , `.cache`
Quand on applique la règle pure de renommage
Alors résultat identique à l'oracle (AF11), sauf la troncature si D-ATT-7 = a (extension conservée : divergence listée)
Validation : unitaire paramétré (`RenameRuleOracleTest`) [back] — Acceptation : égalité ou divergence listée

### SC-ATTACH-032 — Architecture hexagonale (critique)
Étant donné le code d'attachment-service
Quand ArchUnit l'analyse
Alors `domain` sans Spring, JDBC, AWS SDK ni Jackson ; stockage, détection, base derrière des ports `application.port.out` ; aucun `getRequestURI()`/`getServletPath()`/`getPathInfo()` dans la sécurité (B-ADR-5 point 5, B1) ; aucun appel d'un adaptateur réseau (stockage, Gotenberg, HTTP) depuis une méthode exécutée dans `UnitOfWorkPort.inTransaction` ; `spring-data-rest` et JPA absents du classpath
Validation : unitaire (`ArchitectureTest`) [back] — Acceptation : toutes les règles vertes

### SC-ATTACH-033 — Conteneur et réseaux (important)
Étant donné le service `attachment` de compose (profil `attachment`)
Quand Manuel le démarre dans une pile jetable
Alors utilisateur non root, système de fichiers en lecture seule, dossier temporaire **sur disque** d'au moins 2 × 105 Mo (pas un `tmpfs` en mémoire), `mem_limit` justifié par BackAli (100 Mo en flux + image de 60 Mpx sous-échantillonnée), réseaux : `backend` (base), `converter` (Gotenberg, utile dès T3), sortie vers le stockage seulement si le pilote l'exige (AF23) ; aucun port publié dans `docker-compose.yml` ; volume `uploads` monté si pilote `local` ; contrôle de santé vert ; clé JWT **publique** seulement
Validation : CI (`attachment-compose-check`), revue de compose [Manuel] — Acceptation : `docker compose config` conforme, inspection du conteneur conforme

## 4. Code (BackCodeur)
Implémente les squelettes jusqu'au vert, sans route métier publique (les contrôleurs de T1–T3 n'existent pas encore). Le service démarre, se connecte à la base sous le compte `attachment`, applique Flyway sur le schéma `attachment` (§4.1 d'attachment-migration.md : `outbox_message`, `internal_event_receipt`, `scheduler_lock`), expose la santé sur le port de gestion et la commande `--attachment.storage-check`. `X-Taskora-Backend: attachment` ajouté seulement si `ATTACHMENT_ROUTING_MARKER=on`.

## 5. Infrastructure (Manuel)
1. Service `attachment` dans `docker-compose.yml` (profil `attachment`, conditions de SC-ATTACH-033) ; variables par **nom** seulement : `ATTACHMENT_DB_PASSWORD`, `STORAGE_DRIVER`, `AWS_S3_BUCKET`, `AWS_S3_REGION`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_S3_ENDPOINT`, `AWS_S3_PREFIX`, `AWS_S3_PUBLIC_URL`, `GOTENBERG_URL`, le ou les secrets internes décidés en D-ATT-5, `ATTACHMENT_ROUTING_MARKER` ; valeurs factices dans `.env.example`.
2. Init MariaDB : schéma `attachment` et compte (droits transmis par BackAli), idempotent, même mécanique que `board`.
3. nginx : variables `$upstream_attachment_t1` … `$upstream_attachment_t4` (défaut `api:80`) et clés `ATTACHMENT_T1_UPSTREAM` … `ATTACHMENT_T4_UPSTREAM` dans la liste fermée de `taskora-upstream` ; emplacements du §7 d'attachment-migration.md **déclarés mais pointant sur `api:80`** ; en-têtes `nosniff` et CSP de `/uploads/` inchangés. Test de routage SC-ATTACH-018.
4. Jobs CI demandés par BackAli (§2 point 5).
5. Avis écrit à BackAli à l'étape 0 : sortie réseau vers S3 (AF23), dossier temporaire, mémoire, permissions du volume `uploads` (M11), réutilisation de LocalStack ou MinIO en CI.

## 6. Revue (BackReviewer)
Outils habituels (SonarLint/SonarQube, Checker Framework, Spotless + Google Java Format, OpenRewrite, Checkstyle) ; architecture (SC-ATTACH-032) ; intégrité des tests (aucun test modifié après le commit des tests sans écrit de Paul) ; aucune valeur de secret dans le dépôt (`git grep` des noms de variables : valeurs factices seulement) ; journaux (SC-ATTACH-028).

## 7. Frontend
Aucun changement en T0. FrontPierre est seulement consulté pour D-ATT-8 (le front affiche-t-il le message du 502 de l'aperçu ?).

## 8. Cas critiques et limites (T0)
- **Motif de clé** : seule défense de `/uploads` (public, E5) ; toute divergence avec PCRE est un bloquant (SC-ATTACH-020).
- **Contenu actif** : `svg`, `html`, `js`, faux PNG ou PDF ne sont jamais `inline` (SC-ATTACH-021–023).
- **Valeurs limites** : nom de 0, 100, 101, 255, 256 caractères ; extension de 10 et 11 caractères ; fichier de 0 octet ; objet de 100 Mo (flux, mémoire bornée) ; `deleteMany` de 1 000 et 1 001 clés.
- **Fuseau** : mois de la clé en heure de Paris au passage d'un mois et du changement d'heure.
- **Erreurs du stockage** : absent ≠ erreur (une erreur n'est jamais traitée comme « absent », sans quoi l'inspection de board ignorerait un fichier existant, contrat de T4 de board) ; délai, droits refusés, bucket inexistant.
- **Configuration** : identifiants vides (chaîne par défaut), préfixe avec `/` en tête et en fin, point d'accès compatible S3.
- **Secrets** : secret vide, égal à un autre, valeur sentinelle absente des journaux.
- **Concurrence** : sans objet en T0 (aucune écriture métier) ; l'unicité de `storage_key` est couverte en T2.
- **Corbeille, archives, droits, IDOR** : sans objet en T0 (aucune route) ; préparés par les droits SQL de SC-ATTACH-019.

## 9. Critères de sortie de T0
1. SC-ATTACH-018 à 033 couverts chacun par au moins un test vert, dont **tous les critiques** (018, 019, 020, 021, 022, 024, 025, 027, 028, 032) ; aucun test ignoré.
2. Oracle PHP généré par le vrai PHP, versionné, régénérable par un script ; liste des divergences voulues (D-ATT-7, D-ATT-9) relue par Paul.
3. Contrats publiés (opérations listées, garde de couverture verte) ; ADR A-ATT-1 à 7 écrites.
4. Routage : tout sur Symfony (SC-ATTACH-018) en CI ; board et identity inchangés.
5. Revue BackReviewer sans bloquant ; intégrité des tests prouvée (`git log`/`git diff` depuis le commit des tests).
6. `traceability.md` mis à jour par Paul (lignes SC-ATTACH-018 à 033).
7. P3-T0 (démarrage non routé dans la pile `taskora` et `storage-check` réel) : **seulement** avec l'accord de l'utilisateur ; ce n'est pas une condition de validation du code, c'est un prérequis de T1.

## 10. Exigences non fonctionnelles (T0)
- Démarrage du service ≤ 30 s ; santé verte sans dépendre du stockage (le stockage est contrôlé par la commande, pas par la santé, pour qu'une panne S3 ne fasse pas redémarrer le conteneur en boucle).
- Lecture en flux : mémoire du processus indépendante de la taille de l'objet (test sur 100 Mo).
- Sécurité : moindre privilège en base (SC-ATTACH-019) ; secrets AWS seulement dans attachment-service et Symfony.

## 11. Décisions à soumettre
Voir [attachment-migration.md §11](../architecture/attachment-migration.md#11-décisions-à-soumettre-à-lutilisateur) : D-ATT-1 à D-ATT-12. Bloquantes pour **démarrer** T0 : D-ATT-1, 2, 3, 5, 9. Bloquantes pour T1 : D-ATT-4, 10. Bloquantes pour T2 : D-ATT-6, 7, 11, 12. Bloquante pour T3 : D-ATT-8.
