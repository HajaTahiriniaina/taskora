# Revue : attachment-service, mineurs de T4 (PR #106)

BackReviewer, 27/12/2026. Branche `fix/attachment-t4-mineurs`, périmètre `git diff f101a82..346eeb0`.

## 1. Verdict : ACCEPTÉ

Aucun bloquant, aucun majeur, six mineurs (§4). La CI de la PR était encore en cours à la rédaction : le verdict ne vaut qu'avec tous ses jobs verts. La ligne `MINEURS_T4=LEVES` n'est pas écrite (elle attend la CI et la répétition).

### Verdict par point

| Point | Verdict |
|---|---|
| Mineur 1 (place et attente tenues trop longtemps) | Levé au sens d'A-ATT-27 point 3, en S3 et en local : attente d'une place, lectures et attente d'un décodeur partagent 3 s. Voir §2 et m1. |
| Mineur 2 (original retéléchargé) | Levé pour les trois cas demandés (plus de 60 Mpx, petite image légère, autre type) ; d'autres cas restent (m2). |
| Mineur 4 (lien hors racine) | Levé. `download` et `openStream` passent par `realFile` ; S3 non concerné. |
| Mineur 1 de la contre-revue (DV-31) | Levé par le texte (option « préciser ») : décisions, ordre de travail, contrat interne, ADR. Voir m6. |
| `fileToCopy` | Justifié et sûr. |
| Contrat HTTP interne | Inchangé : contrôleur non modifié, mêmes statuts et corps ; l'OpenAPI ne change que des descriptions. |
| Étiquette de révision | Placement et valeurs corrects à la lecture ; l'image n'a pas été construite ici (CI `attachment-image`). |

## 2. Constats demandés

### Ce qui peut encore dépasser 4 s (board) ou 5 s (nginx)
Valeurs confirmées : `SymfonyThumbnailClient.java:39` (connexion 1 s, total 4 s), `frontend/nginx.conf:490-491` (5 s). Le budget ne couvre ni n'interrompt :
- la lecture d'en-tête, le téléchargement et le `put` de la miniature (S3 : connexion 5 s, lecture 60 s, tentative 300 s, rejeux sur `download` et `put`) ;
- un décodage commencé, y compris celui d'un décodeur obtenu à la fin du budget ;
- la lecture de la ligne avant le budget et l'écriture de `thumb_key` après (attente d'une connexion Hikari : 60 s).

L'ADR ne cite que le transfert S3 et le décodage. Effet inchangé : board sert l'original à 4 s.

### Fuites : aucune trouvée
- Place : `release` en `finally` couvre tout ce qui suit `takeSlot`. Le test d'en-tête en échec, avec une seule place, le prouve.
- Décodeur : rendu en `finally` ; l'attente expirée ou interrompue n'en prend pas.
- Connexion S3 : `abort` en `finally`, flux jamais fermé avant. Sonde jetable contre un faux serveur local (200 lectures d'un objet de 100 Mio, 33 octets lus puis `abort`) : 200 appels en 1,2 s, 0,7 Mio émis par appel (tampons réseau), pas de vidange ni d'épuisement du groupe de connexions.
- Fichier temporaire : copie supprimée en `finally` ; l'en-tête est lu sans copie ; la miniature WebP est supprimée par `FileIngestion`.

### `fileToCopy` (`LocalObjectStorage.java:222-235`)
`realFile` rend « absent » quand un parent est un fichier ; sans ce complément, `openStream` perdrait le 500 exigé par `LocalObjectStorageFailureTest.parentIsAFile` (SC-ATTACH-024). La méthode ne lit que des attributs, ne suit pas le lien final, et son erreur ne porte aucun chemin. `LocalObjectStorageFailureTest` : 7 sur 7. `openStream` n'a aucun appelant en production ; `download` n'en a qu'un, la miniature à la demande. Deux effets sans conséquence : une erreur de résolution est journalisée sous l'opération `read` ; `download` d'une clé qui désigne un dossier rend « absent ».

### Étiquette de révision
`ARG` puis `LABEL` en fin d'étape finale, aucune couche coûteuse après. Sans argument ou argument vide : `unknown`, par `docker build` (`${SOURCE_REVISION:-unknown}` du `LABEL`) comme par compose (même repli dans `args`). Le script `att24_revision_t4` (worktree t24, lu seulement) exige en plus 40 caractères hexadécimaux, un commit connu et les trois repères du §7, tous présents à `346eeb0`. L'étiquette reste déclarative (m5).

## 3. Contrôles outillés

| Contrôle | Commande (`services/`, `-pl attachment-service -am`) | Résultat |
|---|---|---|
| Formatage, style | `spotless:check checkstyle:check` | OK |
| Nullité | `clean compile -Pquality` | OK |
| Refactorings | `test-compile rewrite:dryRun` | aucun changement |
| Tests ciblés | `clean verify -Djacoco.skip=true`, architecture, stockage local, `*Thumbnail*`, révision | 92 unitaires et architecture, 0 échec ; 74 IT, 1 échec connu |
| Sonar, couverture, CVE | non lancés ici | CI en cours |

L'échec connu, `LocalObjectStorageIT.localFileDelivery:118` (`/var` contre `/private/var`), a été reproduit sur l'arbre de `c5c4077`, dont le code de production est celui de `f101a82` : il préexiste à la branche.

**Les tests échouent sans le code** : nouveaux tests rejoués sur l'arbre de `c5c4077`, 14 rouges (liens 4, en-tête 2, révision 2, `EnsureThumbnailIT` 3, budget 3). Les autres nouveaux cas sont des témoins, verts avant et après.

**Stabilité** (lecture, une exécution sous macOS sans charge) : les tubes nommés sont synchronisés par l'ouverture en écriture, sans temporisation ; le déblocage en `rw` vaut sous Linux. Les trois cas à 4 s ont environ 1 s de marge sur le budget de 3 s : suffisant en principe, seul risque de faux rouge sur un runner très chargé. Aucune marge ne peut donner un faux vert des cas « sans code » (attente de 30 s).

## 4. Mineurs

1. `EnsureThumbnailService.java:124-135` : la lecture consomme le budget et il est revérifié après le téléchargement. Scénario (S3) : en-tête et téléchargement durent 3 s ou plus, la réponse est `null` sans décodage, à chaque appel. Avant la branche, l'appel finissait, écrivait la clé, et l'appel suivant la rendait. Conforme à A-ATT-27, mais « l'appel suivant réessaie » (DV-29) ne suffit plus pour cet original. Attendu : l'écrire dans la « Limite » de l'ADR (BackAli, Paul), avec les attentes non comptées du §2.
2. `WebpThumbnailGenerator.java` (`decode`) : restent téléchargés à chaque appel sans miniature possible, outre l'image corrompue : WebP de plus de 32 Mio, côté de plus de 65 535 pixels, JPEG progressif (ou WebP) de plus de 12,6 Mpx. Attendu : consigner ces cas au point 2 de l'ADR ; le mineur 2 n'est pas levé pour eux.
3. `EnsureThumbnailService.java:147` : la lecture d'en-tête passe par `readClient`, sans rejeu. Une erreur S3 passagère donne `null`, là où le premier accès (`download`) était rejoué. L'appel suivant réessaie. Attendu : rien, ou le consigner.
4. `EnsureThumbnailHeaderReadTest` et `EnsureThumbnailIT` : l'abandon sans téléchargement n'est prouvé qu'avec un stockage factice et le pilote local ; les nouveaux cas ne sont pas dans `EnsureThumbnailContract`, donc pas joués sur S3 (le chemin de succès l'est). Attendu : remonter les trois refus dans le contrat.
5. `docker-compose.yml:412` : `SOURCE_REVISION` est déclaratif. Un arbre modifié ou une variable restée d'un autre commit produit une étiquette fausse que le script ne peut pas voir ; oubliée, l'image vaut `unknown` et la bascule est refusée. Attendu : au runbook, construire depuis un arbre propre avec `SOURCE_REVISION="$(git rev-parse HEAD)"` sur la même commande.
6. `InspectStorageService.java:18` et `:30` : la Javadoc dit encore « vérifiée avant chaque clé ». Attendu : « entre deux clés ».

## 5. Intégrité des tests

- `git diff c5c4077..346eeb0 -- 'services/**/src/test/**' .github` : vide.
- Depuis `f101a82`, les tests ne reçoivent que des ajouts (0 ligne retirée) ; aucun `pom.xml` modifié.
- Aucun `@Disabled`, aucune exclusion, aucun seuil modifié, aucun code conditionné aux tests.
- Le workflow gagne une étape de contrôle et un argument de construction ; rien n'est retiré.

## 6. Non vérifié

Suites complètes, couverture, Sonar, CVE, Trivy, `compat`, compose, construction d'image et lecture réelle de l'étiquette, répétition CI ; tests sous Linux chargé ; durées réelles de téléchargement et de décodage en production ; mémoire sous charge.
