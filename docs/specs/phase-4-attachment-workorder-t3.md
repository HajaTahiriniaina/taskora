# Ordre de travail — Phase 4, tranche T3 d'attachment-service (aperçus PDF)

```
Fonctionnalité : attachment-service, tranche T3 (GET|HEAD /api/attachments/{id}/preview ; conversion Gotenberg ; preview_key)
Spec : docs/specs/attachments.md (SC-ATTACH-008, 017 volet T3), présent document (SC-ATTACH-053 à 059)
Architecture : attachment-migration.md AF21, AF22, C-AF21, §6 ligne T3, §7.1 ligne T3, §8.2 ligne T3 ; backend-hexagonal.md §11 (A-ATT-1 à 22, nouvelles A-ATT-23 à A-ATT-25)
Contrat : docs/contracts/openapi/attachment-service.yaml (0.3.0, x-tranches.T3 publiée le 16/12/2026 : getAttachmentPreview ; DV-23 à DV-27)
Décisions : D-ATT-8 = b (DV-23), D-ATT-7 = a (DV-12 étendue, DV-24 proposée), U8 = a (non-membre → 404)
Service(s) : attachment-service ; Symfony, board, nginx (emplacement T3 et ATTACHMENT_T3_UPSTREAM déjà sur main), compose (réseau converter déjà rejoint) : aucun changement
Branche : feat/attachment-t3 depuis main (236dfde) ; push après chaque commit ; PR ouverte au commit des tests ; pas de fusion (Paul)
0. BackAli      — §2 : contrat T3, ADR A-ATT-23 à 25, demande CI (docs/ci/requests/attachment-t3.md)
1. BackTesteur  — §3 : tests rouges (commit « test(attachment): tranche T3 »)
2. BackCodeur   — §4 : vert sans toucher aux tests (commit « feat(attachment): tranche T3 »)
3. BackReviewer — §5 : docs/reviews/2026-12-16-attachment-t3.md ; boucle Codeur ↔ Reviewer (3 au plus)
4. BackAli      — §6 : recette ; puis Paul (intégrité, fusion)
```
Auteur : BackAli, 16/12/2026. Modèle : [ordre de travail T2](phase-4-attachment-workorder-t2.md). Le découpage des classes (§3.2) est une proposition ; chaque scénario garde au moins un test dont le `@DisplayName` commence par son identifiant.

## 1. Bilan et règles
- **Acquis de T0 à T2** (réutiliser) : `OfficePreview` (27 extensions, oracle O9), `AttachmentNaming.extension` (O8), `KeyPattern`, `StorageKeyFactory`, `RandomHexPort`, `LegacyClock`, `ObjectStoragePort` (`read`, `put`, `deleteMany`), `UnitOfWorkPort`, `AttachmentAccessQueryPort` (A-ATT-6), `PathIdConverter` (DV-12), filtre Lexik, `ApiErrorAdvice`, `JsonResponseBody` (options 15), garde de méthode (modèle `ContentMethodGateFilter`), `TemporaryFileLayout`, `AttachmentProperties.gotenbergUrl` (`GOTENBERG_URL`, déjà contrôlée).
- **Interdits** (brief commun) : aucun test existant modifié, supprimé ou affaibli (ajouts seulement ; un test de T0–T2 faux par construction → arrêt et signalement à BackAli : fichier, méthode, motif) ; ni `.env` ni secret ; aucune action sur la pile `taskora` ; verrou Docker `/private/tmp/claude-501/s/063802662890/scratchpad/docker-build.lock` pour toute construction d'image, build Maven avec Testcontainers lourd ou pile jetable (`-p taskora-att-t3-<usage>`, `down -v` à la fin) ; ne touchez ni `frontend/**`, ni `docker-compose*.yml`, ni `.github/**`, ni `docs/specs/decisions.md`, ni `traceability.md`.
- **Propriété** : `services/attachment-service/src/test/**` → BackTesteur ; `src/main/**`, `pom.xml` → BackCodeur ; `docs/contracts/**`, `docs/architecture/**`, `docs/ci/requests/attachment-t3.md`, présent fichier → BackAli ; `docs/reviews/2026-12-16-attachment-t3*.md` → BackReviewer, BackAli (recette).

## 2. Étape 0 — BackAli (fait le 16/12/2026)
1. Contrat T3 publié (`getAttachmentPreview` : ordre des 11 points, octets des réponses, 405, 422, 502, 503) d'après `AttachmentController::preview`, `DocumentPreview`, `Attachment::getExtension`, `S3FileStorage::download`, `LocalFileStorage::download`. Ce qui dépend de PHP ou de Gotenberg est figé par SC-ATTACH-058.
2. ADR A-ATT-23 (cas d'utilisation, mise à jour conditionnelle), A-ATT-24 (adaptateur Gotenberg sur `java.net.http`, délais 5 s / 240 s, bornes, concurrence 2), A-ATT-25 (DV-23 à DV-27).
3. Demande CI : `docs/ci/requests/attachment-t3.md`.

## 3. Scénarios de T3 et tests (BackTesteur)

### 3.0 Surcharges (contrat T3 = référence)
- **SC-ATTACH-008** : `budget.xlsx` (vrai XLSX du corpus) : premier appel → un seul `POST /forms/libreoffice/convert` (partie `files`, `filename="document.xlsx"`, octets de l'original), objet `AAAA/MM/<32 hex>/apercu.pdf` écrit (`application/pdf`, options d'AF13), `preview_key` posée, 200 `{"url":"\/uploads\/…\/apercu.pdf"}` (octets exacts) ; second appel → même corps, **0** appel à Gotenberg, **0** appel au stockage. `.zip` → 422 `Aucun aperçu PDF pour ce type de fichier.`, aucun appel. Gotenberg en panne ou délai → **502 D-ATT-8 = b** (DV-23), `preview_key` nulle, aucun objet. Deux appels simultanés → au plus deux conversions, **une** clé retenue, les deux réponses identiques (DV-25, tranche l'HYPOTHÈSE).
- **SC-ATTACH-017** (volet T3) : non-membre → **404** `Ressource introuvable.` (U8 = a, pas 403), identique (statut, corps, en-têtes, nombre de requêtes SQL) à un identifiant inexistant ; aucun appel au stockage ni à Gotenberg.
- **SC-ATTACH-028** (volet T3) : aucun nom, clé, URL de Gotenberg, corps de Gotenberg ni URL signée en `INFO` (et rien de cela en `WARN` non plus) sur tous les chemins de `/preview`.
- **SC-ATTACH-032** (volet T3) : ArchUnit.

### 3.1 Nouveaux scénarios

#### SC-ATTACH-053 — Ordre des contrôles et matrice d'accès de T3 (critique)
Étant donné Alice (owner), Bob (admin), Carla (member), Eve (non-membre), une carte archivée, une carte, une liste, un tableau de la liste dans la corbeille, des jetons identity et Symfony, expiré, absent, mal signé
Quand chacun appelle `GET` et `HEAD /api/attachments/{id}/preview` avec `id` = `abc`, `1abc`, `0`, `-1`, `01`, `99999999999`, `2147483648`, ainsi que `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS`
Alors ordre : méthode (405 avant l'authentification, corps exact `No route found for "<M> http://<hôte><chemin>": Method Not Allowed (Allow: GET)`, sans `Allow`) → jeton (401 Lexik, `WWW-Authenticate: Bearer`) → identifiant (404 `Ressource introuvable.`, aucune requête SQL) → accès (404 ; corbeille → `Cet élément est dans la corbeille.` après l'appartenance ; carte archivée → accès normal) ; `HEAD` = `GET` sans corps ; **aucun** appel au stockage ni à Gotenberg, **aucune** écriture sur un refus (stockage et convertisseur enregistreurs, compteur de lignes)
Validation : sécurité (`T3AccessMatrixIT`, matrice générée depuis le contrat) [back] — Acceptation : 0 accès indu

#### SC-ATTACH-054 — Conversion, clé et réponse (critique)
Étant donné des pièces jointes `budget.xlsx`, `Rapport.DOCX` (extension en majuscules), `notes` sans extension dont la clé finit par `.odt`, `photo.png` renommée `photo.docx`, une pièce jointe avec `preview_key` déjà posée et un nom `archive.zip`, des `preview_key` valant `''` et `'0'`, une pièce jointe de commentaire (`comment_id` posé) et une créée par Symfony
Quand un membre appelle `/preview`
Alors extension = `AttachmentNaming.extension` (nom puis clé, minuscules) ; les 27 extensions d'`OfficePreview` (majuscules et minuscules) convertissent, toute autre → 422 ; `preview_key` connue → 200 avec elle, **sans** contrôle d'extension ni appel ; `''` et `'0'` → conversion ; requête Gotenberg exacte (méthode, chemin, HTTP/1.1, une seule partie `files`, `filename="document.<ext>"`, octets identiques) ; clé `^\d{4}/\d{2}/[a-f0-9]{32}/apercu\.pdf$` conforme à `KeyPattern`, `AAAA/MM` = mois de Paris à la conversion (horloge fixée, passage de mois compris) ; objet écrit avec `application/pdf` et les options d'AF13 (S3 émulé **et** local) ; seule la colonne `preview_key` change (empreinte de la ligne) ; aucune activité, aucun événement d'outbox ; corps 200 en octets exacts (`\/`)
Validation : unitaire (`PreviewKeyRuleTest`, `PreviewKeyFactoryTest`), API et intégration (`AttachmentPreviewIT`, `GotenbergDocumentConverterIT` en WireMock) ; conversion réelle (`GotenbergRealConversionIT`, Testcontainers, image `gotenberg/gotenberg:8@sha256:53073e798c8ef39ea2187e44cb67bab77894ea2509100b94c4fe3b461f7b2996` de compose : DOCX, XLSX, ODT du corpus → objet commençant par `%PDF-`) [back] — Acceptation : requête, clé, objet et ligne exacts

#### SC-ATTACH-055 — Échecs de conversion : 502 explicite (critique)
Étant donné Gotenberg qui refuse la connexion, n'accepte pas la connexion en 5 s, répond après le délai, répond 400, 500, 503, coupe la connexion au milieu du corps, renvoie un corps de plus de 104 857 600 octets (DV-27), ou dont la réponse ne se termine jamais
Quand un membre appelle `/preview`
Alors 502 octets exacts `{"error":"La conversion du document a échoué. Téléchargez-le pour l’ouvrir."}` (`no-cache, private`, `application/json`) ; `preview_key` inchangée ; **aucun** objet écrit ; fichiers temporaires supprimés ; place de conversion rendue ; un appel suivant (Gotenberg rétabli) convertit normalement ; service sain (`/actuator/health` UP pendant et après la panne, Gotenberg hors santé) ; délais par défaut vérifiés : connexion 5 s, réponse 240 s, borne 104 857 600 (propriétés `attachment.preview.*`, les tests de délai les réduisent)
Validation : intégration (`GotenbergDocumentConverterIT`, `PreviewFailureIT`) [back] — Acceptation : statut et octets exacts, aucun effet de bord

#### SC-ATTACH-056 — Stockage et base : original absent, pannes, transaction (critique)
Étant donné un original absent (S3 `NoSuchKey`, fichier local absent), une `storage_key` hors `KeyPattern` (`../x.docx`, `legacy/x.docx`), le stockage indisponible à la lecture, puis à l'écriture du PDF, puis une mise à jour de `preview_key` qui échoue (droit retiré dans un test)
Quand un membre appelle `/preview`
Alors original absent ou clé hors motif → 404 `Ressource introuvable.` (DV-24), **aucun** appel à Gotenberg, aucune lecture hors du stockage ; lecture en panne → 500 `Erreur interne du serveur.`, aucun appel à Gotenberg ; écriture du PDF en panne → 500, `preview_key` inchangée ; mise à jour en échec → 500, `preview_key` inchangée, PDF orphelin journalisé en `WARN` (nombre seulement) ; aucune connexion JDBC tenue pendant la lecture, la conversion et l'écriture (R-ATT7, compteur de connexions actives) ; original jamais chargé en mémoire (allocation du fil < 32 Mio pour un original de 100 Mio, `@Tag("volume")`)
Validation : intégration (`PreviewStorageFailureIT`, `PreviewTransactionIT`) [back] — Acceptation : aucun effet de bord non listé

#### SC-ATTACH-057 — Concurrence : clé unique, suppression pendant la conversion, places (important)
Étant donné un convertisseur simulé qui attend un signal, deux appels simultanés sur la même pièce jointe, une pièce jointe supprimée (par `DELETE` de T2) pendant sa conversion, puis 3 conversions simultanées de pièces jointes différentes avec `attachment.preview.wait` réduit
Quand les appels se terminent
Alors deux appels → au plus deux conversions, une seule `preview_key` en base, **les deux réponses ont la même URL**, le PDF perdant est supprimé du stockage (DV-25) ; pièce jointe supprimée → 404 `Ressource introuvable.`, PDF supprimé, aucune ligne recréée ; 3ᵉ conversion → attend une place, puis 503 `{"error":"Erreur interne du serveur."}` si l'attente dépasse le délai (DV-26), aucun appel à Gotenberg ni au stockage pour elle ; valeurs par défaut 2 places et 120 s vérifiées
Validation : intégration (`PreviewConcurrencyIT`) [back] — Acceptation : une seule clé, aucune fuite de place ni de fichier temporaire

#### SC-ATTACH-058 — Miroir de T3 (critique)
Étant donné la même base, le même stockage et le même Gotenberg (`converter`) pour Symfony et attachment-service, émulateur S3 puis pilote local
Quand le corpus (les cas de SC-ATTACH-008, 053, 054, 056 rejouables, sur des pièces jointes jumelles) est joué contre les deux amonts, puis Gotenberg arrêté
Alors statuts, corps d'erreur (octets) et en-têtes identiques ; pour un 200 : `url` égale hors `AAAA/MM/<32 hex>`, PDF commençant par `%PDF-` des deux côtés, même nombre de pages, objets écrits avec les mêmes options ; Gotenberg arrêté : 502 des deux côtés (corps : DV-23) ; divergences exclues **nommément** : DV-12, DV-23, DV-24, DV-25, DV-26, DV-27 ; aucune autre
Validation : compatibilité (`T3MirrorCompatibilityTest`, `@Tag("compat")`) [back, exécuté par Manuel] — Acceptation : 0 écart non listé

#### SC-ATTACH-059 — Routage et retour arrière de T3 (critique)
Étant donné la pile complète avec les marqueurs de routage
Quand `ATTACHMENT_T3_UPSTREAM` vaut `api:80`, `attachment:8080`, puis `api:80` (`taskora-upstream set`, sans recréer `web`), avec des aperçus créés de chaque côté
Alors `/api/attachments/{id}/preview` (toutes méthodes) suit l'amont de T3 ; restent inchangés : `/content`, `/uploads/**` (T1), `/api/attachments/{id}` et les routes de T2, routes de board ; un aperçu créé par attachment-service est renvoyé tel quel par Symfony (et inversement), diffusé par `/uploads/<preview_key>` avec le nom `<nom sans extension>.pdf` par les deux, et supprimé par le `DELETE` des deux
Validation : compatibilité (`AttachmentRoutingT3CompatTest`, `T3RollbackInteropCompatTest`, `@Tag("compat")`) [Manuel] — Acceptation : 100 % sur l'amont attendu, 0 écart d'interopérabilité

### 3.2 Classes proposées
| Scénario(s) | Classe(s) | Type |
|---|---|---|
| 008, 054 | `AttachmentPreviewIT` (S3 émulé et local), `PreviewKeyRuleTest`, `PreviewKeyFactoryTest`, `GotenbergRealConversionIT` | API, unitaire, intégration |
| 017, 053 | `T3AccessMatrixIT` | sécurité |
| 055 | `GotenbergDocumentConverterIT` (WireMock), `PreviewFailureIT` | intégration |
| 056 | `PreviewStorageFailureIT`, `PreviewTransactionIT` | intégration |
| 057 | `PreviewConcurrencyIT` | intégration |
| 058 | `T3MirrorCompatibilityTest` (`@Tag("compat")`) | compatibilité |
| 059 | `AttachmentRoutingT3CompatTest`, `T3RollbackInteropCompatTest` (`@Tag("compat")`) | compatibilité |
| 028 (T3) | `LogHygieneT3IT` (nouvelle) | sécurité |
| 032 (T3) | `ArchitectureT3Test` (nouvelle) : `DocumentConverterPort` dans `application.port.out` ; `java.net.http` seulement dans `adapter.out.gotenberg` ; `application` sans `java.net.http` ; aucun appel à `DocumentConverterPort` ni `ObjectStoragePort` depuis un `TransactionalWork` ni `application.tx` | ArchUnit |
| Non-régression | suites T0, T1, T2 | inchangées, vertes |

Doubles : convertisseur WireMock (pannes réelles du transport) pour l'adaptateur ; convertisseur enregistreur (`DocumentConverterPort` remplacé dans le contexte de test, avec signal d'attente) pour les IT de service et de concurrence. Sortie attendue : `./mvnw -B -ntp -pl attachment-service -am verify` compile, échoue sur les seuls tests de T3. Commit `test(attachment): tranche T3` ; rapport : classes, nombre de tests par scénario, SHA.

## 4. Étape 2 — BackCodeur (commit `feat(attachment): tranche T3`)
1. Cas d'utilisation `GetAttachmentPreviewUseCase` (`application.port.in`), `GetAttachmentPreviewService` (`application.service`), ordre d'A-ATT-23 point 2.
2. Ports : `DocumentConverterPort` (nouveau) ; `AttachmentWritePort.updatePreviewKeyIfAbsent` ; relecture de `preview_key` ; réutiliser `ObjectStoragePort`, `AttachmentAccessQueryPort`, `RandomHexPort`, `UnitOfWorkPort`, `LegacyClock`.
3. Adaptateurs : `adapter.out.gotenberg.GotenbergDocumentConverter` (A-ATT-24, `java.net.http`, aucune dépendance nouvelle) ; JDBC (requête paramétrée, colonne `preview_key` seule) ; contrôleur `adapter.in.web` (`GET`, `HEAD`) ; garde de méthode de `/preview` (405 `Allow: GET`) ; sémaphore de conversion ; propriétés `attachment.preview.*` avec les valeurs par défaut du contrat (aucune variable d'environnement nouvelle).
4. Domaine : `PreviewKeyRule` (clé « vraie » de PHP), fabrication de la clé `apercu.pdf`.
5. Erreurs : `ConversionFailedException` → 502 (DV-23) dans `ApiErrorAdvice` ; original absent ou clé hors motif → 404 ; place non obtenue → 503 générique.
- Vert attendu : `./mvnw -B -ntp -pl attachment-service -am verify` complet (sous le verrou), `spotless:check`, `rewrite:dryRun` sans changement. Push après chaque commit.

## 5. Étape 3 — BackReviewer (`docs/reviews/2026-12-16-attachment-t3.md`)
1. Intégrité : `git diff <sha-test-t3>..HEAD -- services/attachment-service/src/test` vide ; `git diff origin/main..<sha-test-t3> --diff-filter=MD -- services/attachment-service/src/test` vide (ajouts seulement) ; aucun `@Disabled`, `assume*`, seuil abaissé, exclusion.
2. Outils habituels (Sonar, Checker Framework, Spotless, OpenRewrite, Checkstyle, ArchUnit).
3. Contrôles ciblés : aucun appel à Gotenberg ni au stockage dans une transaction ; accès avant tout appel ; fichiers temporaires et place de conversion rendus sur tous les chemins ; aucun nom, clé, URL ni corps de Gotenberg journalisé ; requête paramétrée, colonne `preview_key` seule ; original et PDF jamais en mémoire ; délais et bornes du contrat ; aucune nouvelle dépendance.
4. Classement bloquant / majeur / mineur.

## 6. Recette (BackAli) et sortie de T3
- Critiques `vert` : SC-ATTACH-008, 017 (T3), 053, 054, 055, 056 ; importants : 057, 028 (T3), 032 (T3). 058 et 059 : `écrits`, `verts` quand les passes T3 d'`attachment-compat` existent (demande `docs/ci/requests/attachment-t3.md`).
- CI verte sur la PR (jobs existants).
- Bascule : hors de cet ordre (T2 basculée, contrôles de T+1 h et T+4 h conformes, D-T2T4-SURV-3 par analogie ; répétition de T3 ; accord de l'utilisateur).

## 7. Décisions proposées à Paul
| Réf. | Proposition | Motif |
|---|---|---|
| DV-23 | D-ATT-8 = b appliquée : 502 avec le message de la spec | décision de l'utilisateur (09/12/2026) |
| DV-24 | `/preview` : original absent ou `storage_key` hors motif → 404 `Ressource introuvable.` | cohérent avec DV-11 (D-ATT-7 = a) ; une clé hors motif ne doit jamais être lue (frontière de sécurité de `KeyPattern`) |
| DV-25 | mise à jour conditionnelle de `preview_key` : la première clé gagne, même URL pour les deux appelants, PDF perdant supprimé ; ligne supprimée pendant la conversion → 404 | tranche l'HYPOTHÈSE de SC-ATTACH-008 ; évite les PDF orphelins d'AF21 sans verrou tenu pendant 240 s |
| DV-26 | 2 conversions simultanées par instance, attente ≤ 120 s, puis 503 générique | borne `/tmp` et les fils de Tomcat ; Gotenberg traite de toute façon les conversions LibreOffice en file |
| DV-27 | PDF rendu > 100 Mio → 502 | borne l'espace temporaire ; un aperçu de plus de 100 Mio n'est pas affichable dans la visionneuse |
| E12 (T3) | DV-12 étendue à `/preview` | cohérence avec T1 et T2 |
