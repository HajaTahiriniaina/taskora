# Ordre de travail — Phase 4, tranche T4 d'attachment-service (port de stockage de board)

```
Fonctionnalité : attachment-service, tranche T4 (POST /internal/storage/inspect, /internal/storage/release, /internal/attachments/{id}/thumbnail) ; adresse fixe web:8088
Spec : attachments.md ; SC-COMMENT-007, 013, 023, SC-CARD-018, 037, SC-TRASH-011, 017 (comportement repris) ; présent document (SC-ATTACH-060 à 069)
Architecture : attachment-migration.md §3, §6 ligne T4, §7.2, §8.2 ; backend-hexagonal.md §11 (A-ATT-26 = T4)
Contrat : attachment-service.internal.yaml 0.2.0 ; symfony.internal.yaml (second secret) ; board-service.internal.yaml (description)
CI : docs/ci/requests/attachment-t4.md — Manuel
Service(s) : attachment-service (lots A et B), backend Symfony (lot C), board-service (lot D), nginx/compose/CI (lot E, Manuel)
Branche : feat/attachment-t4, depuis main f85026c (T0 à T3 fusionnées)
0. BackAli      — §2 (fait)
1. BackTesteur  — §4 et §5 : squelettes, puis tests rouges
2. BackCodeur   — §5 : lots A, B, C, D ; Manuel : lot E
3. BackReviewer — §7 : une revue par lot, boucle Codeur ↔ Reviewer (3 au plus)
4. BackAli      — §9 : recette ; puis Paul (intégrité, fusion)
```
Auteur : BackAli, 22/12/2026. Modèles : [T3 d'attachment](phase-4-attachment-workorder-t3.md) et ordre de travail T3 de notification (PR #77). **Aucun code ni test écrit à l'étape 0.** Les noms de classes sont une proposition ; chaque scénario garde au moins un test dont le `@DisplayName` commence par son identifiant.

## 1. Bilan
### 1.1 Acquis (à réutiliser, pas à réécrire)
| Acquis | État |
|---|---|
| `ObjectStoragePort` (`info`, `read`, `put`, `deleteMany`) | S3 et local ; « absent » distinct d'« erreur » ; lots de 1 000 |
| `KeyPattern`, `StorageKey` | une clé hors motif ne peut pas atteindre un adaptateur |
| `ThumbnailRule`, `WebpThumbnailGenerator`, `FileIngestion#thumbnail` | miniatures de T2 (DV-21 comprise) |
| `MimeRefinement` | types bureautiques affinés à l'envoi, **pas encore** dans `LocalObjectStorage#info` |
| `attachment.internal_event_receipt` | créée par Flyway V2 ; **aucune migration en T4** |
| Droits du compte `attachment` | `UPDATE (thumb_key)` et schéma `attachment` déjà accordés ; **aucun `GRANT` en T4** |
| `INTERNAL_SECRET_BOARD_TO_ATTACHMENT` | déjà exigé par attachment-service ; absent d'`api` et de `board` |
| `ATTACHMENT_T4_UPSTREAM`, `$upstream_attachment_t4` | déjà gérés par `taskora-upstream` ; il manque les trois emplacements nginx |

### 1.2 Ce que fait board, et qui contraint T4
| Appel | Délai de lecture de board | Si l'appel échoue |
|---|---|---|
| `inspect` | 3 s | commentaire avec fichier → **503**, rien n'est écrit (U10) |
| `thumbnail` | 4 s | l'original sert de couverture ; aucune erreur visible |
| `release` (outbox `symfony-storage`) | 20 s | 404, 413, 5xx, délai → rejoué sans limite ; **400, 401 ou 409 → `FAILED`, définitif** |

**Risque principal : un 401 sur `release`**, dû à un secret mal posé. Les lignes sont déjà purgées et les fichiers ne seraient jamais supprimés. Il fixe l'ordre du §8.

### 1.3 Écarts trouvés dans le contrat publié en T0 (corrigés à l'étape 0)
- `release` : « clé ignorée et non comptée » contredisait A-ATT-2 et DV-6. Elle est **comptée dans `skipped`**.
- Délai de board pour `release` : 20 s depuis T5 de board (et non 3 s) ; pour `thumbnail` : 4 s (et non 5 s).
- Délais de nginx ramenés juste au-dessus de ceux de board, pour que board décide seul du rejeu : 5 s, 5 s et 25 s (au lieu de 5 s, 10 s et 120 s).

### 1.4 Règles et propriété
- Aucun `.env` lu ni affiché ; pile `taskora` (port 8080) intouchable, **sondes comprises** ; piles jetables `-p taskora-att-t4-<usage>`, sur d'autres ports, détruites par `down -v` ; verrou `/private/tmp/claude-501/s/063802662890/scratchpad/docker-build.lock` pour Testcontainers, images et piles.
- Tests → BackTesteur seul. Aucun test existant modifié hors de la liste du §6, **et seulement après l'accord consigné par Paul**. Autre test faux par construction → arrêt et signalement (fichier, méthode, motif).
- Contrats, ADR, présent fichier → BackAli. `decisions.md`, `traceability.md` → Paul. nginx, compose, CI → Manuel.
- Nouveaux ports plutôt que l'extension d'interfaces existantes : les doublures des tests T0 à T3 restent compilables. `AttachmentProperties`, `BoardProperties` et `ConfigurationGuard` ne changent pas.
- **Dépendance** : les lots C, D et E touchent les mêmes fichiers que la PR #77 (notification T3). Ils partent de `main` **après sa fusion**. Les lots A et B n'en dépendent pas.

## 2. Étape 0 — choix techniques arrêtés (détail : A-ATT-26)
### 2.1 Sécurité et ordre des contrôles
Chaîne `/internal/**` séparée, choisie sur le chemin routé. Secret (401 `Accès interne refusé.`, avant toute lecture du corps, toute requête SQL et tout appel au stockage) → route (404 `Ressource introuvable.`, y compris pour une autre méthode que `POST`) → corps → effet. Jamais de JWT. import-service ajoutera son propre secret sur son propre chemin en T2 d'import : rien n'est anticipé ici.

### 2.2 `inspect`
Lecture seule. Clés interrogées l'une après l'autre ; clé hors `KeyPattern` → `null` sans appel. Échéance globale de **2,5 s**, vérifiée **entre deux clés seulement** : au-delà, 500 (DV-31), car board a cessé d'attendre à 3 s. Un appel au stockage isolé n'est pas interrompu et peut durer jusqu'aux délais S3 ; board abandonne à 3 s et rend 503 sans rien écrire, et l'inspection, en lecture seule, se termine sans destinataire. En pilote local, le type passe par `MimeRefinement` : board enregistre ce type dans `attachment.mime_type`, et un `.docx` de commentaire ne doit pas y devenir un type générique.

### 2.3 `release` et idempotence croisée
Reçu lu d'abord ; suppression de toutes les clés ; reçu écrit **après**, dans une transaction courte. Symfony et attachment-service ont chacun **leur** table de reçus, ce qui suffit : les clés sont aléatoires et jamais réutilisées, donc supprimer deux fois est sans effet.

| Croisement (même `eventId`) | Résultat |
|---|---|
| Symfony a tout supprimé, réponse perdue, rejeu vers Java | objets absents = succès ; 200 |
| Java a supprimé une partie puis échoué, rejeu vers Symfony | Symfony supprime le reste ; 200 |
| Deux livraisons simultanées | deux 200, objets supprimés, un reçu par service au plus |

- Clé hors `KeyPattern` (DV-6) : jamais transmise, comptée dans `skipped`, `WARN` avec un nombre. Symfony, lui, la supprime. Une ancienne clé non conforme laisserait donc un fichier orphelin : la bascule exige `V-ATT1 = 0` (§8).
- Pilote local : toutes les clés sont essayées, puis une erreur donne 500 et un rejeu (DV-30). Symfony ignore ces erreurs sans trace.

### 2.4 `thumbnail`
Ligne lue sans contrôle de corbeille ni d'appartenance (parité) → clé connue ou non-image : `thumb_key` rendue telle quelle → original copié dans un fichier temporaire → miniature de T2 → `put` → mise à jour **conditionnelle** de `thumb_key`. Aucun appel au stockage dans une transaction. Deux appels simultanés gardent une seule clé (DV-28). Au plus 2 miniatures à la fois ; budget d'attente de 3 s pour tout l'appel, attente d'un décodeur comprise, puis `thumbKey: null` (DV-29, A-ATT-27) : l'original sert de couverture et l'appel suivant réessaie. Tout échec du stockage ou du décodage → 200 `null` (parité) ; échec de la base → 500.

### 2.5 Adresse fixe, secrets et recréation de board
- nginx, écoute 8088 : trois emplacements, `POST` seul, URI fixe sans chaîne de requête, sans rejeu.
- board : `STORAGE_INTERNAL_URL` et `INTERNAL_SECRET_BOARD_TO_ATTACHMENT`. **Les deux vides → comportement actuel.** Une seule posée, secret de moins de 32 caractères ou égal à un autre secret (celui de notification compris) → refus de démarrer. Compose ne transmet le secret à board **que si l'adresse est posée**.
- La destination d'outbox `symfony-storage` garde son nom : les messages déjà en base restent livrables.
- Symfony accepte l'ancien **ou** le nouveau secret sur ces trois endpoints seulement, avec les règles de SC-NOTIF-038 (dont : nouveau égal à un secret d'identity ou de notification → ignoré avec un `ERROR`, l'ancien reste accepté ; nouveau égal à l'ancien → tout refusé).
- board est recréé **une fois**, les deux amonts (`NOTIFICATION_T3`, `ATTACHMENT_T4`) encore à `api:80`. Ensuite, bascule et retour ne touchent que l'amont.

## 3. Scénarios de T4
### 3.1 Scénarios existants, rejoués contre attachment-service
| Scénario | Priorité | Points propres à T4 | Validation |
|---|---|---|---|
| SC-COMMENT-007, 013, 023 | critique | commentaire avec fichiers par l'adresse fixe ; stockage en panne → 503, rien d'écrit | intégration, miroir |
| SC-TRASH-011, 017 | critique | purge → outbox → fichiers supprimés | intégration, miroir |
| SC-CARD-018, 037 | important | couverture avec miniature ; échec → original | intégration, miroir |
| SC-ATTACH-028 | critique | aucune clé, nom, secret ni corps dans les journaux des trois endpoints, tous niveaux | sécurité (`LogHygieneT4IT`) |
| SC-ATTACH-032 | critique | contrôleurs → ports entrants seulement ; ni stockage ni miniature dans une transaction | ArchUnit (`ArchitectureT4Test`) |

### 3.2 Nouveaux scénarios
#### SC-ATTACH-060 — Sécurité et ordre des contrôles des endpoints internes (critique)
Étant donné attachment-service démarré
Quand on appelle `/internal/**` sans secret, avec un secret vide, faux, d'un autre appelant, avec un JWT valide seul, par un chemin encodé, inconnu ou une autre méthode, puis `/api/**` et `/uploads/**` avec le seul secret interne
Alors sans le bon secret : 401 `Accès interne refusé.` partout sous `/internal/**`, sans lecture du corps, ni SQL, ni stockage ; avec lui : chemin inconnu ou autre méthode → 404 `Ressource introuvable.` ; `/api/**` reste en 401 Lexik et `/uploads/**` public, inchangés
Validation : sécurité (`InternalStorageSecurityIT`) [back] — Acceptation : statuts et octets exacts, 0 effet

#### SC-ATTACH-061 — Inspection (critique)
Étant donné des objets présents, absents, une clé hors motif, une clé numérique, 50 clés, en S3 émulé et en local
Quand board demande `inspect`, puis avec un corps vide, `[]`, sans `keys`, `keys` objet, vide, de 51 éléments, en double, de 256 points de code, puis avec un stockage qui répond 403, 500 ou trop lentement
Alors une entrée par clé, `objects` toujours objet ; absent ou hors motif → `null`, **aucun** appel pour la seconde ; `{type, size}` sinon ; en local, `.docx`, `.xlsx`, `.odt`, `.doc` ont leur type officiel ; corps vide ou sans `keys` → 400 `Le champ "keys" est obligatoire.` ; `[]` → 400 `JSON invalide.` ; autres → 400 `Le champ "keys" est invalide.` ; erreur du stockage ou échéance de 2,5 s → 500 pour toute la requête, jamais `null` ; aucune écriture
Validation : API, intégration (`InspectStorageIT`), unitaire à horloge fixe [back] — Acceptation : corps exacts, 0 `null` à tort

#### SC-ATTACH-062 — Libération (critique)
Étant donné 1, 1 001 et 5 000 clés, dont absentes, en double, hors motif (`../x`, `/etc/x`, `legacy/x.png`)
Quand board demande `release`, rejoue le même `eventId` (casse différente comprise), puis envoie un corps vide, un champ inconnu, un `eventId` invalide, 5 001 clés
Alors 200 `{released, skipped}` : clés distinctes conformes, clés distinctes hors motif ; ces dernières ne sont **jamais** transmises ; rejeu → `{0, 0}` sans appel au stockage ; 400 au message exact du contrat, sans effet ; un reçu en UTC par `eventId`
Validation : API, intégration deux pilotes (`ReleaseStorageIT`) [back] — Acceptation : objets restants et compteurs exacts

#### SC-ATTACH-063 — Libération : pannes et rejeu (critique)
Étant donné un lot S3 en erreur partielle, un délai, un fichier local non supprimable parmi d'autres, une base coupée au moment du reçu, deux livraisons simultanées
Quand `release` est appelé puis rejoué une fois la panne levée
Alors 500 sans reçu à chaque panne ; en local, les autres fichiers sont supprimés malgré l'erreur ; rejeu → 200 et tous les objets absents ; livraisons simultanées → deux 200, un reçu, aucun `ERROR` ; aucune connexion JDBC tenue pendant la suppression
Validation : intégration (`ReleaseFailureIT`) [back] — Acceptation : 0 objet restant après rejeu, 0 reçu prématuré

#### SC-ATTACH-064 — Miniature à la demande (critique)
Étant donné une image de commentaire sans miniature, une image de T2 avec miniature, une petite image, un PDF, un `thumb_key` à `''` et `'0'`, un original absent ou hors motif, un `mime_type` non image, une carte dans la corbeille
Quand board demande `thumbnail`, puis avec un identifiant inconnu, `01`, `2147483648`
Alors miniature WebP créée selon T2 et seule la colonne `thumb_key` change ; clé existante rendue sans appel au stockage ; petite image, PDF, original absent ou hors motif, `mime_type` non image → `null`, ligne inchangée ; corbeille ignorée ; identifiant inconnu ou non canonique → 404 `Ressource introuvable.`
Validation : API, intégration deux pilotes (`EnsureThumbnailIT`) [back] — Acceptation : clé, objet et ligne exacts

#### SC-ATTACH-065 — Miniature : concurrence et pannes (important)
Étant donné deux appels sur la même image, trois sur des images différentes avec un décodeur lent, une ligne supprimée pendant le décodage, un stockage en panne à la lecture puis à l'écriture, une base en panne à la mise à jour
Quand les appels se terminent
Alors une seule `thumb_key`, la même dans les deux réponses, objet perdant supprimé ; au plus 2 à la fois, le troisième reçoit `null` après 3 s ; ligne supprimée → 404 et objet supprimé ; stockage en panne → 200 `null` ; base en panne → 500 ; fichiers temporaires et places toujours rendus ; aucune transaction pendant le stockage ou le décodage
Validation : intégration (`EnsureThumbnailConcurrencyIT`) [back] — Acceptation : 0 fuite, 0 miniature orpheline hors panne de base

#### SC-ATTACH-066 — Emplacements nginx de l'adresse fixe (critique)
Étant donné l'écoute 8088 et des amonts factices
Quand on appelle les trois chemins (avec `?x=1`, juste sous puis au-dessus de la limite de corps), une autre méthode, des chemins voisins, un identifiant non numérique, le claim, les notifications, et les mêmes chemins sur l'écoute 80
Alors seul le `POST` exact est relayé, vers `api` ou `attachment` selon `ATTACHMENT_T4_UPSTREAM`, sans chaîne de requête, secret transmis ; au-dessus de 32 Kio (`inspect`), 4 Kio (`thumbnail`), 2 Mio (`release`) → 413 ; le reste → 404 JSON ; claim et notifications inchangés ; écoute 80 → 404 ; commutation sans recréation ni 5xx
Validation : statique et script nginx [infra] — Acceptation : amont et statut exacts

#### SC-ATTACH-067 — Configuration de board (critique)
Étant donné board avec : aucune des deux variables ; une seule ; les deux ; un secret court ou égal à un autre, celui de notification compris
Quand il démarre, puis inspecte, demande une miniature et libère
Alors respectivement : Symfony direct avec l'ancien secret (inchangé) ; refus de démarrer sans valeur dans le message ; les **trois** appels vont à `STORAGE_INTERNAL_URL` avec le nouveau secret **seulement** ; refus. Un message `symfony-storage` écrit avant la recréation est livré après ; les notifications gardent leur propre adresse et leur propre secret
Validation : intégration (WireMock ; `StorageEndpointConfigIT`, `StorageFixedAddressIT`) [back] — Acceptation : adresse et en-tête exacts, 0 message perdu

#### SC-ATTACH-068 — Double secret côté Symfony (critique)
Étant donné `api` avec l'ancien et le nouveau secret, puis le nouveau vide, puis des valeurs égales
Quand on appelle les trois endpoints de stockage, `/internal/notifications` et le claim
Alors les deux secrets sont acceptés sur les trois endpoints **seulement** ; nouveau vide → ancien seul ; ancien vide → nouveau seul ; nouveau égal à l'ancien → 401 pour tous et `ERROR` ; nouveau égal à un secret d'identity ou de notification → ignoré avec `ERROR`, l'ancien reste accepté ; notifications et claim refusent le nouveau secret ; aucune valeur journalisée
Validation : sécurité (PHPUnit, `InternalStorageSecondSecretTest`) [back] — Acceptation : matrice complète

#### SC-ATTACH-069 — Miroir, bascule et retour sans perte (critique)
Étant donné une pile jetable, pièces jointes jumelles, pilotes S3 émulé et local
Quand le corpus de SC-ATTACH-061, 062 et 064 est joué contre les deux amonts, puis le §8 déroulé (bascule, retour, nouvelle bascule) sous des commentaires avec fichier, des couvertures et des purges continus
Alors statuts et corps JSON décodés identiques, hors miniature (clé, octets) et divergences nommées ; chaque commentaire a ses fichiers, chaque purge supprime ses objets ; outbox `PENDING = 0` après 5 min, `FAILED` sans hausse ; un message livré à un amont puis rejoué à l'autre est sans effet ; 0 × 5xx pendant les commutations
Validation : compatibilité (`T4MirrorCompatibilityTest`, `AttachmentRoutingT4CompatTest`, `ReleaseCrossReplayCompatTest`), répétition [Manuel, BackAli] — Acceptation : 0 écart non listé, 0 objet restant

Divergences admises au miroir : DV-6, DV-7 (local), DV-12, DV-21, DV-28, DV-29, DV-30, DV-31. Aucune autre.

## 4. Tests (BackTesteur)
| Lot | Classes proposées |
|---|---|
| A | `InternalStorageSecurityIT`, `InspectStorageIT`, `ReleaseStorageIT`, `ReleaseFailureIT`, `LocalObjectStorageT4Test` (types affinés, suppression complète), `LogHygieneT4IT`, `ArchitectureT4Test` |
| B | `EnsureThumbnailIT`, `EnsureThumbnailConcurrencyIT` |
| C | `backend/tests/Controller/InternalStorageSecondSecretTest.php` |
| D | `StorageEndpointConfigIT`, `StorageFixedAddressIT` |
| E | `compat/T4MirrorCompatibilityTest`, `AttachmentRoutingT4CompatTest`, `ReleaseCrossReplayCompatTest` (`@Tag("compat")`) ; `frontend/docker/tests/nginx-routing-storage-internal.sh` (Manuel) |

- **Commit 1, squelettes** : signatures des ports, cas d'utilisation et contrôleurs des lots A et B (corps `UnsupportedOperationException("BackCodeur")`). **Commit 2, tests rouges** : `test(attachment): tranche T4`, référence d'intégrité. Les tests des lots C, D et E suivent, après la fusion de la PR #77, dans un commit de référence par lot.
- Non-régression : suites T0 à T3 inchangées et vertes.

## 5. Lots de code
Fichiers de production disjoints. A et B dépendent du commit de squelettes ; C, D et E, de la fusion de la PR #77.

| Lot | Contenu | Fichiers (seul propriétaire) |
|---|---|---|
| **A — inspection et libération** | `InspectStorageUseCase`, `ReleaseStorageKeysUseCase` ; `StorageReleaseReceiptPort` et `JdbcStorageReleaseReceipt` ; transaction du reçu ; contrôleur ; filtre de secret ; chaîne `/internal/**` ; erreurs JSON | `adapter.in.web.InternalStorageController`, `InternalErrorAdvice`, `adapter.in.web.security.InternalSecretFilter`, `config.SecurityConfig`, `InternalStorageConfig`, `adapter.out.storage.LocalObjectStorage`, nouveaux fichiers cités |
| **B — miniature** | `EnsureThumbnailUseCase` ; `ThumbnailCandidateQueryPort`, `ThumbnailKeyWritePort` et leurs `Jdbc*` ; transaction de mise à jour ; places | `adapter.in.web.InternalThumbnailController`, `InternalThumbnailConfig`, `application.service.FileIngestion` (extraction de la miniature, sans changement de comportement), nouveaux fichiers cités |
| **C — Symfony** | second secret sur trois endpoints | `InternalCaller.php`, `InternalStorageController.php`, `InternalThumbnailController.php` |
| **D — board** | propriétés séparées `board.storage.*`, garde, choix de l'adresse et du secret pour les trois clients | `StorageEndpointProperties` (nouveau), `T2CardsConfig`, `T4Config`, `T5Config`, `application.yml` de board |
| **E — infrastructure (Manuel)** | trois emplacements 8088, variables de compose (vides par défaut), `.env.example`, scripts, CI | `frontend/nginx.conf`, `docker-compose.yml`, `.env.example`, `frontend/docker/tests/**`, `.github/**` |

- Jonction A–B : `InternalErrorAdvice` et la chaîne de sécurité (lot A) couvrent aussi le contrôleur de B. Les tests de B passent par la chaîne : B est **vert après la fusion de A**.
- Vert par lot : `./mvnw -B -ntp -pl attachment-service -am verify` (A, B) ; `-pl board-service -am verify` (D) ; PHPUnit (C) ; scripts nginx et compose (E). Commits : `feat(attachment): T4, inspection et libération`, `feat(attachment): T4, miniature`, `feat(symfony): …`, `feat(board): …`, `ci(attachment): …`.
- C, D et E sont **sans effet** tant que les variables sont vides : ils peuvent être fusionnés avant A et B.

## 6. Tests existants rendus faux par construction (accord de Paul requis)
| Test | Aujourd'hui | Après T4 | Lot |
|---|---|---|---|
| board `config/NginxClaimListenerStaticTest#onlyClaimIsRelayed` | liste exacte : claim et notifications (après la PR #77) | liste exacte : ces deux-là et les trois emplacements de stockage | E |
| `frontend/docker/tests/nginx-routing-notification-internal.sh`, `check_refusals` (créé par la PR #77) | `POST /internal/storage/inspect` → 404 de nginx | chemin remplacé par `/internal/storage/inconnu`, toujours en 404 ; le vrai chemin est couvert par SC-ATTACH-066 | E |
| `.github/scripts/attachment-compose-check.sh`, point 5 | la définition d'`api` ne varie pas avec `INTERNAL_SECRET_BOARD_TO_ATTACHMENT` | `api` exceptée pour cette seule variable, avec un contrôle exact des porteurs du secret (`api`, `attachment`, et `board` si l'adresse est posée) | E |

Aucune assertion n'est retirée sans être remplacée par une assertion au moins aussi stricte. Restent valables à la lecture (non exécutés) : `AttachmentRoutingCompatTest` (ne contrôle que l'absence du marqueur, amont T4 à `api:80`), `ContractCoverageTest`, `ClaimFixedAddressCompatTest`, `nginx-routing-import.sh`, `StorageInteropCompatTest`. L'oracle PHP d'attachment ne garde aucun des fichiers PHP modifiés.

## 7. Revue (BackReviewer)
`docs/reviews/<date>-attachment-t4-lot-<a|b|c|d>.md` : intégrité depuis les commits de référence (seuls écarts admis : §6) ; outils habituels ; `SecurityConfig` et `InternalSecretFilter` ligne à ligne, chaîne `/api/**` inchangée ; reçu écrit après la suppression ; clé hors motif jamais transmise ; erreur jamais rendue comme « absent » ; aucun stockage ni décodage en transaction ; requêtes paramétrées, colonne `thumb_key` seule ; aucune clé ni secret dans les journaux ; double secret comparé en temps constant.

## 8. Déploiement et bascule (procédure pour Manuel ; rien n'est lancé dans ce circuit)
Prérequis : T5 de board et T3 d'attachment basculées et conformes à T+4 h ; aucune autre tranche en surveillance (D-NOTIF-9) ; secret posé par l'utilisateur dans l'environnement d'`api`, de `board` et d'`attachment` ; `--attachment.verify=check` avec `V-ATT1` = 0 sur les trois compteurs (sinon arrêt, question 3).

1. Déployer l'image T4 d'`attachment` ; `--attachment.storage-check` vert.
2. Recréer `api` avec le second secret (avec celui de notification T3 si elle est prête).
3. Déployer `web` avec les emplacements 8088, amont T4 à `api:80`.
4. **Sondes sans effet**, avec le nouveau secret, vers `api:80`, `attachment:8080` puis `web:8088` :
   - `inspect` avec `{}` → **400** `Le champ "keys" est obligatoire.` ;
   - `release` avec `{}` → **400** `Le champ "eventId" est obligatoire.` ;
   - `thumbnail` sur `2147483647` → **404** avec le bon secret, **401** sans secret (nginx rend le même 404 : seul le 401 prouve le relais).
   - Tout autre résultat → **arrêt**, `board` n'est pas touché.
5. Recréer `board` **une fois** avec `STORAGE_INTERNAL_URL` et son secret, et les deux variables de notification T3 si elle est prête. Amonts toujours à `api:80`.
6. Recette par l'adresse fixe, encore servie par Symfony : commentaire avec fichier, couverture, suppression définitive d'une carte de recette. Outbox `symfony-storage` : `PENDING = 0`, `FAILED` sans hausse.
7. `verify=baseline` (attachment et board), puis `taskora-upstream set ATTACHMENT_T4_UPSTREAM=attachment:8080`. Rejouer l'étape 6 ; `verify=check` à T0+1 min, T+1 h et T+4 h.

Si notification T3 et attachment T4 partagent les étapes 2 à 6, leurs **bascules** (étape 7) restent séparées par une surveillance complète.

**Retour arrière** : `taskora-upstream set ATTACHMENT_T4_UPSTREAM=api:80`, et rien d'autre. `board` n'est pas recréé ; les messages en attente partent vers Symfony ; rien à recopier. Ordre LIFO : T4 avant T3. **Interdits** tant que `board` utilise le nouveau secret : remettre une image d'`api` ou de `web` antérieure aux étapes 2 et 3 (`release` perdu par 401, ou commentaires avec fichier en 503).

**Si un message `symfony-storage` passe `FAILED`** : corriger la cause, puis le remettre en `PENDING` par une action de Manuel (question 4). Le rejeu est sans danger.

## 9. Critères de sortie
1. SC-ATTACH-060 à 065, 067, 068, 028 et 032 (volets T4) verts en CI ; SC-ATTACH-066 et le miroir de SC-ATTACH-069 verts sur pile jetable.
2. 0 test ignoré ; tests existants modifiés = ceux du §6, avec accord consigné ; intégrité prouvée.
3. Revues des lots A à D sans point bloquant ; CI de la PR verte.
4. Avec les variables vides, `board` et `api` se comportent comme avant (tests existants verts).
5. Conditions de **bascule**, pas de fusion : passes CI de T4, répétition du §8 (SC-ATTACH-069), prérequis du §8, go selon les règles en vigueur.

## 10. Questions pour Paul
| Réf. | Question | Recommandation |
|---|---|---|
| D-ATT-T4-1 | Autoriser les modifications de tests du §6 ? | **Oui**, par BackTesteur (scripts : Manuel), en commit séparé |
| D-ATT-T4-2 | Accepter les écarts visibles : DV-28 (une seule miniature gardée), DV-29 (couverture sans miniature si plus de 2 à la fois), DV-30 (suppression locale en échec rejouée au lieu d'être ignorée), DV-31 (inspection trop lente → 503 du commentaire, comme aujourd'hui après 3 s ; l'échéance de 2,5 s n'est vérifiée qu'entre deux clés, précision du 27/12/2026) ? | **Oui** |
| D-ATT-T4-3 | Si la mesure trouve d'anciennes clés hors motif, leurs fichiers ne seraient plus supprimés à la purge. Que faire ? | **Ne pas basculer T4 tant que le compte n'est pas 0** ; décider alors sur le nombre réel. Si 0 : garder DV-6 |
| D-ATT-T4-4 | Autoriser d'avance Manuel à remettre en `PENDING` un message de suppression passé `FAILED`, une fois la cause corrigée ? | **Oui** (rejeu sans effet nuisible), avec un compte rendu |
| D-ATT-T4-5 | Notification T3 peut être prête bien avant T4, qui attend la bascule de T3 d'attachment. Poser quand même `STORAGE_INTERNAL_URL` lors de la recréation de `board` pour T3 ? | **Oui si les lots C, D et E de T4 sont fusionnés et les sondes de l'étape 4 vertes sur `api:80` et `web:8088`** : une seule coupure, amont T4 laissé à `api:80`. Sinon T3 seule (décision T3-2) |

## Décisions de Paul (22/12/2026, par délégation)
- **D-ATT-T4-1 = oui** : les 3 modifications de tests listées, par BackTesteur (Manuel pour les scripts CI), en commit séparé, sans retrait d'assertion.
- **D-ATT-T4-2 = oui** : DV-28 à DV-31 acceptés.
- **D-ATT-T4-3** : pas de bascule tant que `V-ATT1` n'est pas à 0.
- **D-ATT-T4-4 = oui** : relance d'un message `FAILED` après correction de la cause, avec compte rendu.
- **D-ATT-T4-5 = oui**, si C, D et E sont fusionnés et les sondes vertes ; sinon T3 de notification seule.

## Décisions de Paul (23/12/2026, ambiguïtés relevées par les lots A et B)
- **SC-ATTACH-028, « tous niveaux »** : `com.taskora` en DEBUG, racine en INFO. La racine en DEBUG ou TRACE est interdite en production.
- **Miniature d'une ligne `image/png` dont l'objet est en réalité un JPEG** (SC-ATTACH-064, lot B) : `thumbKey: null`, ligne inchangée, comme `Uploads::thumbnail`. Test à ajouter dans `EnsureThumbnailIT` avant le lot B. L'inspection, elle, rend le type réel (pilote local) ou enregistré (S3), comme Symfony.
- **SC-ATTACH-064** : « image » se juge sur l'extension de la clé, comme Symfony.

## Décisions de Paul (23/12/2026, après la revue des lots A à E)
- **B1** : appliquer la proposition d'OpenRewrite dans `InternalStorageController`. **B2** levé : les classes compat T4 sont écrites et vertes en CI.
- **Mineurs 1, 2 et 4** : acceptés pour la fusion (parité ou dégradation sans perte), à reprendre avant la bascule de T4.
- **Mineur 3, compartiment ou racine absents rendus « absent »** : à corriger avant la fusion, test rouge d'abord ; `inspect` doit répondre 500 (SC-ATTACH-061 : une erreur du stockage n'est jamais « absent »).
- **Mineur 5** : couvert par la sonde de l'étape 4 du §8.

## Décisions de Paul (23/12/2026, stockage absent)
- **S3** : après un `HEAD` 404, un `GET` d'un octet distingue le compartiment absent (`NoSuchBucket` → erreur) de la clé absente. Un compartiment reconnu sain est mémorisé 30 s ; la fenêtre est acceptée.
- **`HEAD /content`** garde son 404. **`release` avec une racine locale absente** reste un succès, comme aujourd'hui.
- **Volume local démonté avec point de montage vide** : non détectable, limite acceptée (la production utilise S3).
