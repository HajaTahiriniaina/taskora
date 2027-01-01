# Application mobile Taskora (Ionic + Capacitor, Android, hors ligne)

Plan établi en lecture seule : rien n'a été modifié, installé ni exécuté dans Docker, aucun `.env` lu. Périmètre retenu : **Android seulement**, consultable et utilisable **hors ligne**, iOS possible plus tard.

## 0. Versions (vérifiées sur le web le 30/12/2026)

| Élément | Cible | Sur le Mac ou dans le front | Action |
|---|---|---|---|
| Capacitor | [9.2.1](https://registry.npmjs.org/@capacitor/cli/latest) | absent | à ajouter |
| @ionic/angular | [9.1.2](https://registry.npmjs.org/@ionic/angular/latest), [Angular 18 à 22](https://ionicframework.com/docs/reference/support), zoneless par défaut | Angular ^22.3, zoneless | compatible |
| Node | [24 minimum](https://capacitorjs.com/docs/updating/9-0) ; [Angular 22](https://angular.dev/reference/versions) demande ^24.15 sur la branche 24 | par défaut **16.20.1** ; 24.23.0 déjà présent dans nvm | `nvm use 24` et un `.nvmrc` |
| Android Studio | [2026.1.4 minimum](https://capacitorjs.com/docs/getting-started/environment-setup) | **2025.3** | mettre à jour |
| SDK Android | min API 26, compile/target API 37 | plateformes jusqu'à 36 (build-tools 37.0.0 présents) | installer l'API 37 |
| JDK / Gradle / AGP | [JDK 17 minimum](https://developer.android.com/build/releases/agp-9-4-0-release-notes), Gradle 9.8.2, AGP 9.4.1 | JDK 17 et 21 présents | rien |
| Émulateur | image avec Google Play (nécessaire pour les notifications) | aucun détecté dans `~/.android/avd` | en créer un |

> **RISQUE OUVERT : le lot 0 n'a pas encore été essayé sur un vrai téléphone** (au 31/12/2026). Le stockage sécurisé,
> la base chiffrée en release et l'accès au serveur ne sont prouvés que sur l'émulateur de la CI.
> **Règle : aucun lot suivant (2 et plus) avant cet essai, sauf décision de l'utilisateur.** L'essai dans le navigateur
> ne le remplace pas. Marche à suivre : `docs/mobile.md` §3 et §4.
> **Décision du 01/01/2027** : l'utilisateur accepte ce risque pour les lots 2, 3 et 4 (voir plus bas). Le risque reste ouvert.

## 1. Réutilisation du front et organisation

**Réutilisable presque tel quel** (`frontend/src/app/` au moment du plan ; dans `frontend/projects/core/src/` depuis le lot 1) :
- `core/models.ts`, `core/api.service.ts`, `core/search-keyword.ts`, `core/server-message.ts` ;
- `pages/board/card-format.ts`, `pages/board/activity-text.ts` ;
- `shared/rich-text.ts` (assainissement DOMPurify), `shared/time-ago.pipe.ts`, avatar, icônes.

**À adapter :**
- `api.service.ts` a `base = '/api'` en dur : rendre l'adresse injectable.
- `auth.service.ts` lit `localStorage` de façon synchrone : introduire un stockage de jeton abstrait.
- `auth.interceptor.ts` déconnecte sur tout 401 : comportement interdit sur mobile (la file hors ligne serait perdue).
- Les URL relatives `/uploads/...` contenues dans les textes riches et les pièces jointes doivent devenir une adresse absolue ou un fichier local.
- Le lien « copier » utilise `location.origin`, qui donnerait `https://localhost` : prévoir une adresse publique configurable.

**À réécrire** : les écrans (`board.component.ts` fait 899 lignes, pensé pour le bureau), les dialogues sweetalert2 (remplacés par ceux d'Ionic), `push.service.ts` (Web Push).

**Texte riche** : ne jamais éditer une description mise en forme dans une simple zone de texte, la mise en forme serait détruite. Réutiliser l'éditeur Tiptap avec une barre réduite, ou laisser en lecture seule.

**Organisation recommandée : même dépôt, même workspace Angular.**
- `frontend/projects/core` : bibliothèque partagée (modèles, API, logique pure).
- `frontend/projects/mobile` : application Ionic, avec son dossier `android/`.
- Un seul `package.json`, donc une seule version d'Angular.
- Un projet séparé ferait diverger les modèles. Un simple alias TypeScript vers `frontend/src` risque de charger deux copies d'Angular.
- À prévoir : `.dockerignore` (l'image web ne doit pas embarquer le mobile), filtres de chemins de la CI, et une fenêtre où les autres agents front ne touchent pas à `core/`.

## 2. Hors ligne : la conception

### 2.1 Stockage local

| Option | Verdict |
|---|---|
| [`@capacitor-community/sqlite` 9.0.0](https://registry.npmjs.org/@capacitor-community/sqlite/latest) | **Recommandé** : Android et iOS, chiffrement SQLCipher, transactions |
| IndexedDB | [Considéré comme temporaire](https://capacitorjs.com/docs/guides/storage), pas de chiffrement intégré : écarté |
| Preferences | Petits réglages seulement |
| SQLite « enterprise » d'Ionic | Offre commerciale, inutile ici |

Point de vigilance : la version 9.0.0 date du 12/12/2026 et Capacitor 9 active R8 en build release. Les mainteneurs [signalaient ce risque](https://github.com/capacitor-community/sqlite/issues/716) : **tester une build release dès le lot 0**.

SQLite reste derrière une interface `LocalStore`. Les écrans lisent **toujours** la base locale ; la synchronisation la met à jour.

### 2.2 Ce qui est consultable hors ligne
- Tableaux, listes, cartes non archivées, avec description, checklist, commentaires, étiquettes, membres, champs personnalisés.
- Miniatures et couvertures : téléchargées automatiquement.
- Pièces jointes complètes : à la demande (« disponible hors ligne »), avec plafonds (proposition : 25 Mo par fichier, 500 Mo au total ; la limite serveur est 100 Mo).
- Aperçus PDF de documents Office : mis en cache seulement après une première ouverture en ligne. L'affichage d'un PDF dans la webview Android est à valider (pdf.js ou ouverture par une autre application).
- Hors périmètre : historique d'activité, archives, corbeille.

### 2.3 Synchronisation descendante
Aujourd'hui les cartes sont paginées par liste et le détail se demande carte par carte. Ajouter `GET /api/boards/{id}/snapshot` (tout le tableau, avec `ETag`, réponse 304 si rien n'a changé). L'application remplace sa copie en une transaction, **sans écraser les opérations encore en attente**.

**Recommandation : instantané complet avant tout delta.** Les tables métier n'ont pas de `updated_at`, et commentaires, checklists et étiquettes sont supprimés physiquement. Un delta `?since=` exigerait une révision par tableau, des traces de suppression (« tombstones ») et la couverture des écritures faites par attachment et import dans la même base. À faire seulement si le volume le justifie. Avec l'instantané, les suppressions sont prises en compte d'elles-mêmes. Un 403 ou 404 sur un tableau efface sa copie locale.

### 2.4 Écriture hors ligne (file d'actions)
Chaque modification devient une opération persistée : `{clé UUID, type, cible, champs, valeurs d'origine, version de base, état}`, rejouée dans l'ordre.

**Changements côté Spring** (migrations Flyway, et mise à jour du schéma d'une base neuve) :
1. **Idempotence** : en-tête `Idempotency-Key` sur les créations (carte, commentaire, élément de checklist, pièce jointe), mémorisé par utilisateur dans la même transaction que l'écriture, purgé après 30 jours. Aujourd'hui cet en-tête n'existe que sur les routes internes d'import.
2. **Identifiants** : les `id` restent des entiers serveur. L'application utilise un identifiant provisoire local et le remplace à la confirmation, y compris dans les opérations suivantes. Le numéro `#12` d'une carte n'apparaît qu'après synchronisation.
3. **Versions** : colonne `version` sur `card` et `checklist_item`, envoyée en `If-Match`, réponse 409 avec l'état actuel. L'en-tête reste facultatif, le web ne change pas.
4. **Bascule d'assignation** : `POST /api/cards/{id}/assignees` inverse l'état, donc un rejeu annule l'action. Ajouter `PUT` et `DELETE /api/cards/{id}/assignees/{userId}`. Vérifier de même toute autre route de type bascule (favori).

**Conflits :**
- champs différents modifiés de part et d'autre : réapplication automatique ;
- même champ : l'utilisateur choisit entre « la mienne » et « celle du serveur » ;
- déplacement : la dernière intention l'emporte ; si la liste n'existe plus, la carte reste en place et l'utilisateur est prévenu ;
- carte supprimée : le texte saisi est conservé et peut être recréé ;
- commentaires : simple ajout, sans conflit.

L'historique et les notifications porteront l'heure de synchronisation, pas celle de la saisie.

**Actions permises hors ligne (première version)** : créer, modifier et déplacer une carte ; checklist ; commentaire ; échéance, priorité, étiquettes, assignation. **En ligne uniquement** : gestion des tableaux, listes et membres, suppressions, archives, import.

### 2.5 Session, chiffrement, effacement
- Le jeton dure 7 jours, sans rafraîchissement ni révocation, et le front considère un jeton expiré comme une déconnexion. Hors ligne, l'utilisateur serait mis dehors.
- **Ajouter dans identity-service un jeton de rafraîchissement** (rotatif, haché en base, 60 jours, révoqué à la déconnexion et au changement de mot de passe). Le web reste inchangé.
- Hors ligne, les données locales restent lisibles même si le jeton est expiré. Au retour du réseau : rafraîchissement, puis envoi de la file. En cas de refus : demander la reconnexion **sans rien effacer**.
- Jetons et clé de la base dans l'Android Keystore : [`@aparajita/capacitor-secure-storage` 9.0.0](https://registry.npmjs.org/@aparajita/capacitor-secure-storage/latest) (compatible Android et iOS).
- Base chiffrée par SQLCipher ; fichiers dans le stockage privé de l'application ; sauvegarde automatique Android désactivée.
- Déconnexion volontaire : avertir s'il reste des actions non envoyées, puis effacer base, fichiers, jetons et abonnement push. Même effacement si un autre compte se connecte.
- Verrouillage biométrique : plus tard.

## 3. Autres changements backend

| Sujet | État actuel | À faire |
|---|---|---|
| Authentification | `Authorization: Bearer`, sans cookie, CSRF désactivé | convient à une webview ; seul le rafraîchissement manque |
| CORS | aucune configuration (le web est en même origine) | liste blanche à la passerelle : `https://localhost` (Android) et `capacitor://localhost` (iOS plus tard) ; autoriser `Authorization`, `Content-Type`, `Idempotency-Key`, `If-Match`, `If-None-Match` ; exposer `ETag` |
| Erreurs émises par nginx (413) | sans en-têtes CORS | à couvrir, sinon l'application les confondra avec une coupure réseau |
| Envoi de fichiers | multipart, 100 Mo | [`@capacitor/file-transfer`](https://capacitorjs.com/docs/apis/http) pour les gros fichiers, avec progression ; appareil photo et sélecteur de fichiers |
| Aperçu et téléchargement | `/api/attachments/{id}/content` avec jeton ; `/uploads/<clé>` **public** | rien d'obligatoire ; l'accès public à `/uploads` est un écart déjà accepté (E5) |
| Liens profonds | routes `/boards/:id?card=` | `taskora://` maintenant ; les App Links exigent un domaine HTTPS public, donc plus tard |

**Notifications.** Le Web Push ne fonctionne pas dans la webview. Utiliser [`@capacitor/push-notifications`](https://capacitorjs.com/docs/apis/push-notifications) (9.0.3) avec FCM.
- La spec prévoit déjà `kind = fcm` (`docs/specs/notifications-push.md`).
- Ajouter une route d'enregistrement d'appareil `{kind, platform, token}`, rendre `p256dh` et `auth` facultatifs, et ajouter un adaptateur FCM HTTP v1 derrière un port d'envoi commun. APNs s'ajoutera là.
- Le backend local suffit : il n'a besoin que d'une sortie Internet vers Google, aucune adresse publique.

## 4. Atteindre le backend local

- **Recommandation, pour l'émulateur comme pour un téléphone en USB** : `adb reverse tcp:8080 tcp:8080`, puis l'application appelle `http://localhost:8080`. Ni adresse IP à gérer, ni certificat.
- HTTP en clair : l'autoriser **uniquement dans la build debug** (configuration de sécurité réseau limitée à `localhost`). L'origine de l'application est [`https://localhost`](https://capacitorjs.com/docs/config) : le contenu mixte vers `http://localhost` est à prouver au lot 0.
- Repli émulateur : `http://10.0.2.2:8080`. Ces deux solutions n'exposent rien sur le réseau.
- En Wi-Fi (`http://IP-du-Mac:8080`) : possible, mais trafic en clair avec mots de passe, et Android 17 [demande la permission réseau local](https://capacitorjs.com/docs/updating/9-0). Si nécessaire, passer par HTTPS (certificat local mkcert ou tunnel). Déconseillé pour l'instant.

## 5. Écrans

**MVP** : connexion et inscription ; mes tableaux (favoris) ; tableau (listes à balayer, cartes, recherche) ; fiche carte (description, checklist, échéance, priorité, étiquettes, membres, commentaires, pièces jointes) ; réglages (compte, état de synchronisation, espace hors ligne, déconnexion) ; indicateur hors ligne ; actions en attente et conflits.

**Lot suivant** : notifications (liste et push), historique, profil, filtres avancés, création de tableaux et de listes, membres et invitations.

**Plus tard** : réglages de tableau (étiquettes, champs personnalisés, fond), archives, corbeille, éditeur riche complet, mentions. L'import Trello reste sur le web.

## 6. Lots

Avant chaque lot, Paul fige les scénarios et le contrat OpenAPI. Les tests sont écrits avant le code.

| # | Contenu | Tests | Agent | Dépend de | Charge |
|---|---|---|---|---|---|
| 0 | Preuve technique : outillage, application vide sur émulateur, connexion au backend local, CORS, SQLite chiffré en build release, décision sur les PDF | parcours Maestro de connexion ; test des en-têtes CORS | Manuel, FrontPierre, BackAli (CORS) | prérequis | moyen |
| 1 | Bibliothèque `core` extraite, web inchangé | Vitest et Playwright existants au vert | FrontPierre | 0 | moyen |
| 2 | Jeton de rafraîchissement | JUnit et API : rotation, rejeu, révocation | BackAli | 0 | moyen |
| 3 | Instantané de tableau avec `ETag` | contrat, droits, corbeille, 304 | BackAli | 0 | moyen |
| 4 | **Lecture hors ligne** : coquille Ionic, base locale, synchronisation, écrans en lecture, cache des fichiers | unitaires avec base et réseau simulés ; Maestro en mode avion | FrontPierre | 1, 2, 3 | grand |
| 5 | **Écriture en ligne**, déjà via la couche de commandes qui portera la file | composants ; Maestro | FrontPierre | 4 | moyen |
| 6 | Backend pour l'écriture hors ligne : idempotence, versions, assignation explicite | rejeu en double, requêtes concurrentes, 409 | BackAli | 3 | moyen |
| 7 | **Écriture hors ligne** : file, identifiants provisoires, conflits | ordre, reprise après arrêt de l'application, coupure pendant l'envoi, 401 avec file non vide | FrontPierre | 5, 6 | grand |
| 8 | Notifications FCM et liens profonds | adaptateur avec FCM simulé ; essai manuel | BackAli, FrontPierre | 2, prérequis Firebase | moyen |
| 9 | Écrans des lots suivants | composants ; Maestro | FrontPierre | 5 | grand |
| 10 | Distribution : signature, APK, CI de build | build release installée et lancée | Manuel | 4 (CI de build dès le 0) | petit |

**En parallèle** : 1, 2 et 3 après le lot 0 ; 6 pendant 4 et 5 ; 8 indépendamment de 4 à 7.

**Coupures réseau à tester** :
- mode avion (`adb shell cmd connectivity airplane-mode enable`) ;
- serveur injoignable avec réseau actif (`adb reverse --remove tcp:8080`) : l'état « en ligne » du téléphone ne suffit pas à décider ;
- réponse perdue après écriture : une seule carte doit être créée.

## 7. Prérequis et coûts pour vous

| Besoin | Coût | Nécessaire pour |
|---|---|---|
| Mettre à jour Android Studio, installer l'API 37, créer un émulateur | gratuit | lot 0 |
| Téléphone Android avec débogage USB | déjà en votre possession ou non | essai réel |
| Projet Firebase, `google-services.json` et clé de compte de service (à déposer vous-même, jamais commités) | [FCM est gratuit](https://firebase.google.com/pricing) | lot 8 seulement |
| Clé de signature Android (à conserver précieusement) | gratuit | distribution |
| Compte Google Play | [25 USD une fois](https://support.google.com/googleplay/android-developer/answer/6112435) ; un compte personnel récent exige [12 testeurs pendant 14 jours](https://support.google.com/googleplay/android-developer/answer/14151465?hl=en) avant la production | publication seulement |
| Serveur public en HTTPS | hébergement à chiffrer | tout usage hors de votre Mac |

**Sans aucun compte**, tous les lots sauf le 8 sont faisables, y compris l'installation sur votre téléphone par `adb` ([non concerné par la vérification des développeurs](https://developer.android.com/blog/posts/android-developer-verification-rolling-out-to-all-developers-on-play-console-and-android-developer-console)).

Tant que le SaaS reste sur le Mac, le téléphone ne synchronise que branché (ou sur le même réseau). Débranché, il fonctionne en mode hors ligne.

## 8. Décisions à trancher

| # | Question | Recommandation |
|---|---|---|
| 1 | Périmètre hors ligne : lecture d'abord, ou lecture et écriture dès le MVP ? | **Lecture d'abord (lot 4), écriture hors ligne ensuite (lot 7)**, les deux avant de déclarer le MVP terminé. Vous essayez l'application plus tôt, et l'architecture prévoit l'écriture dès le départ. |
| 2 | Actions permises hors ligne | La liste du 2.4 |
| 3 | Conflit sur un même champ | Vous demander, ne jamais écraser en silence |
| 4 | Pièces jointes hors ligne | Miniatures automatiques, fichiers à la demande, 25 Mo par fichier et 500 Mo au total |
| 5 | Durée de session mobile | 60 jours de rafraîchissement |
| 6 | Organisation du code | Même workspace (section 1) |
| 7 | Notifications dans le MVP ? | Non, juste après : elles exigent Firebase |
| 8 | Accès au backend | USB avec `adb reverse` ; pas d'exposition réseau |
| 9 | Publication sur Google Play | Plus tard ; APK direct pour l'instant |
| 10 | Identifiant de l'application | À choisir avant le lot 0, par exemple `com.<votre-domaine>.taskora` (difficile à changer après publication) |

Plateforme : la décision est prise, Android maintenant.

## Ajouter iOS plus tard

Règles à respecter dès maintenant : uniquement des plugins Android et iOS ; tout code propre à une plateforme isolé derrière une interface (`LocalStore`, stockage de jeton, push, fichiers) ; `capacitor://localhost` déjà dans la liste CORS ; champ `platform` sur les appareils push ; pas de dépendance au seul bouton retour Android dans la navigation.

Il faudra alors : ajouter la plateforme iOS (Xcode 27, iOS 16 minimum, Swift Package Manager), un compte développeur Apple payant (environ 99 USD par an, à revérifier), choisir entre APNs direct et un plugin Firebase qui fournit un jeton FCM sur les deux plateformes, adapter le HTTP local et les zones d'affichage sûres, puis refaire les tests sur appareil.

## Non vérifié
- Le bon fonctionnement réel des plugins sous Capacitor 9 en build release, le contenu mixte vers `localhost` et la réception FCM sur émulateur : à prouver aux lots 0 et 8.
- Les valeurs de `.env` (amonts nginx) n'ont pas été lues : Manuel doit confirmer que toutes les routes `/api` passent bien par la passerelle avant d'y placer le CORS.

### Fichiers clés pour l'implémentation
- `frontend/projects/core/src/api.service.ts`
- `frontend/src/app/core/auth.service.ts`
- `frontend/angular.json`
- `frontend/nginx.conf`
- `services/board-service/src/main/java/com/taskora/board/application/service/CardPlacementService.java`

## Décisions validées par l’utilisateur (30/12/2026)

- n° 1 : consultation hors ligne d’abord (lot 4), puis écriture hors ligne (lot 7), les deux avant de considérer le MVP terminé.
- n° 2 à 9 : recommandations du plan validées (actions hors ligne du 2.4, conflit tranché par l’utilisateur, miniatures automatiques et fichiers à la demande 25 Mo / 500 Mo, session de 60 jours, même workspace, notifications après le MVP, USB avec adb reverse, Google Play plus tard).
- n° 10 : identifiant de l’application validé : com.taskora.app
- Essais sur le téléphone de l’utilisateur en USB (pas d’émulateur) ; la CI garde ses propres tests automatiques.
- Lot 0 lancé par l’utilisateur le 30/12/2026 ; essais par câble USB ou débogage sans fil, toujours avec `adb reverse`.

## Lot 0 : preuve technique

Application minimale dans `frontend/projects/mobile` : connexion, compte connecté, page de contrôle technique. La page de contrôle disparaît au lot 4. Aucun écran métier, aucune extraction de `core` (lot 1).

### Règles
- **CORS** : la gateway autorise `https://localhost` et `capacitor://localhost`, comparaison exacte, sans `Access-Control-Allow-Credentials` (jeton Bearer, pas de cookie).
- **Le web ne change pas** : un navigateur envoie `Origin` sur ses `POST`, même en même origine, et nginx transmet `Host` sans le port. Une origine absente ou hors liste n'est donc **jamais refusée** par la gateway : la requête suit son cours et la réponse ne porte aucun en-tête CORS (le navigateur bloque lui-même la lecture).
- **HTTP en clair** : seulement en build debug, seulement vers `localhost`.
- **Secrets** : jeton et clé de la base dans l'Android Keystore ; jamais dans un journal ni à l'écran.
- **Secours `API_GATEWAY_UPSTREAM=legacy`** : la gateway est contournée, l'application mobile n'y a donc pas accès. Accepté.

### Scénarios
| Id | Priorité | Étant donné / Quand / Alors | Validation (pôle) |
|---|---|---|---|
| SC-MOB-001 | critique | Étant donné une origine de la liste, quand elle envoie un pré-contrôle `OPTIONS` sur une route de `/api`, alors la gateway répond 2xx elle-même, sans jeton et sans appeler le service, avec l'origine exacte, les méthodes, et `Authorization`, `Content-Type`, `Idempotency-Key`, `If-Match`, `If-None-Match` | API (backend) |
| SC-MOB-002 | critique | Étant donné une origine de la liste, quand elle appelle `/api`, alors toute réponse (2xx, 401 de la gateway, 404, 429 de la limite de connexion, 5xx d'un service arrêté) porte **un seul** `Access-Control-Allow-Origin`, `Vary: Origin`, et `ETag` et `Retry-After` exposés | API (backend) |
| SC-MOB-003 | critique | Étant donné une origine hors liste (`http://localhost`, `https://localhost:8443`, `https://localhost.exemple.com`, `null`), quand elle appelle `/api`, alors la réponse est la même que sans `Origin`, sans en-tête CORS | sécurité (backend) |
| SC-MOB-004 | critique | Étant donné le web en même origine (`Origin: http://localhost:8080`, `Host: localhost`), quand il envoie `POST`, `PATCH` ou `DELETE`, alors rien ne change | API (backend) |
| SC-MOB-005 | critique | Étant donné un compte valide, quand l'utilisateur se connecte dans l'application, alors son nom s'affiche et le jeton est dans le stockage sécurisé, retrouvé après redémarrage | unitaire, Maestro (frontend) |
| SC-MOB-006 | important | Étant donné un mauvais mot de passe, une limite atteinte (429) ou un serveur injoignable, quand l'utilisateur se connecte, alors chaque cas a son propre message et l'e-mail saisi reste | unitaire (frontend) |
| SC-MOB-007 | critique | Étant donné une build **release** (R8 actif), quand la page de contrôle écrit puis relit la base, et après redémarrage, alors la valeur est retrouvée et le fichier de base est chiffré (pas d'en-tête SQLite en clair, ouverture refusée sans la clé) | Maestro (frontend), essai sur téléphone |
| SC-MOB-008 | critique | Étant donné la build release, quand on inspecte l'APK, alors ni HTTP en clair, ni débogage, ni sauvegarde automatique ne sont autorisés ; identifiant `com.taskora.app`, API minimale 26, cible 37 | contrôle CI (DevOps) |
| SC-MOB-009 | important | Étant donné une déconnexion volontaire, quand elle est confirmée, alors jeton, base et clé sont effacés | unitaire (frontend) |

### Précisions acceptées (Paul, 30/12/2026)
- SC-MOB-002 : seule exception, le 400 d'une cible illisible (`/api/boards/%zz`) ou d'une tête HTTP refusée par Netty, émis avant tout filtre. L'application n'en produit pas.
- La release d'essai n'a pas d'adresse de serveur (HTTP en clair interdit) : SC-MOB-005 s'essaie en debug, SC-MOB-007 en release.
- Avant le lot 4 : savoir supprimer une base locale qui ne s'ouvre plus (point I2 de la revue).

### Hors du lot 0
- En-têtes CORS sur les erreurs émises par nginx lui-même (413) : avec le premier envoi de fichier (lot 5).
- Jeton de rafraîchissement (lot 2) : à l'expiration, le lot 0 demande une reconnexion.

## Lot 1 : bibliothèque partagée et essai dans le navigateur

`frontend/projects/core` contient ce que le web et le mobile partagent : modèles, client d'API, mot-clé de recherche, message du serveur, formats de carte, textes d'activité, texte riche assaini, « il y a… », avatar, icônes. Rien des lots 2 et suivants.

### Règles
- **Le web ne change pas à l'usage** : `/api` en même origine, `localStorage`, même réaction à un 401, mêmes adresses de fichiers et mêmes liens copiés.
- **Import par module** (`@taskora/core/api.service`), sans fichier qui réexporte tout : un tel fichier grossissait le bundle initial du web de 12,7 Ko.
- **Adresses** : `API_BASE_URL` pour l'API ; `PublicUrls.file()` pour `/uploads/…` et `PublicUrls.link()` pour les liens copiés. Les gabarits du web gardent leurs adresses relatives.
- **401** : `sessionInterceptor` applique la règle fournie par l'application. Le web déconnecte ; le mobile oublie le jeton seul et garde la base et sa clé.
- **Frontières** : ni Capacitor, ni Ionic, ni `projects/mobile` dans le web ou dans `core` (ESLint) ; l'image web reçoit `projects/core`, rien du mobile.
- **Essai navigateur** : les stockages de remplacement sont en mémoire et n'existent que dans la configuration de construction `browser`. Aucun choix n'est fait à l'exécution.

### Scénarios
| Id | Priorité | Étant donné / Quand / Alors | Validation (pôle) |
|---|---|---|---|
| SC-MOB-010 | critique | Étant donné le web après l'extraction, quand on l'utilise, alors les requêtes vont à `/api`, les fichiers à `/uploads/…` et les liens copiés à l'adresse de la page, comme avant | unitaire, Playwright existant (frontend) |
| SC-MOB-011 | critique | Étant donné un 401 hors `/auth/`, quand la réponse arrive, alors le web déconnecte comme avant, et le mobile demande une reconnexion sans effacer la base ni sa clé | unitaire (frontend) |
| SC-MOB-012 | important | Étant donné le mobile, quand il appelle l'API ou affiche un texte riche, alors les adresses `/api` et `/uploads/…` portent celle de son serveur, et une adresse externe reste inchangée | unitaire (frontend) |
| SC-MOB-013 | critique | Étant donné l'image web, quand on la construit, alors elle reçoit `projects/core` seule et son bundle ne contient aucun code mobile | contrôle CI, ESLint (DevOps, frontend) |
| SC-MOB-014 | important | Étant donné `npm run mobile:serve`, quand l'utilisateur se connecte puis recharge la page, alors le compte s'affiche, le bandeau « Mode essai navigateur : données non chiffrées, non conservées » reste visible, le rechargement déconnecte et rien n'est gardé par le navigateur | Playwright (frontend) |
| SC-MOB-015 | critique | Étant donné les remplaçants du navigateur, quand on construit les APK debug et release, alors ils en sont absents ; placés dans le dossier que Capacitor copie, ils sont refusés | unitaire, contrôle CI avec contre-épreuve (DevOps) |
| SC-MOB-016 | critique | Étant donné une version normale ouverte dans un navigateur, quand l'utilisateur se connecte, alors elle refuse avant d'envoyer le mot de passe et n'écrit rien dans le navigateur | unitaire, Playwright (frontend) |
| SC-MOB-017 | important | Étant donné le mode essai navigateur, quand la page de contrôle s'affiche, alors le chiffrement est « non vérifiable ici », jamais « oui » | unitaire, Playwright (frontend) |

### Essayer dans le navigateur
Commandes et limites : `docs/mobile.md` §9. **Ce mode ne vérifie pas** : le chiffrement SQLite, le Keystore, R8 et la release, le HTTP en clair d'Android, le CORS réel de `https://localhost`, le cycle de vie et le bouton retour, le mode avion, les performances, la WebView du téléphone.

### Constats
- `@ionic/cli` 7.2.1 n'est **pas** une dépendance : 6 vulnérabilités dont 1 critique et 2 hautes, sans correctif publié (31/12/2026), 209 paquets, 45 Mo. `ionic.config.json` est fourni, donc `ionic serve` fonctionne pour qui a déjà cette CLI.
- `cap copy` et `cap sync` journalisent l'échec du contrôle préalable et n'effectuent pas la copie, mais **sortent 0**. `mobile:debug` et `mobile:release` jouent donc le même contrôle eux-mêmes, avant `cap sync`.
- Le plugin de stockage sécurisé écrit dans `localStorage`, en clair, quand il tourne dans un navigateur : l'application ne l'appelle plus hors d'un téléphone.

## Décision de l'utilisateur (01/01/2027) : lots 2, 3 et 4 sans attendre l'essai sur téléphone

L'utilisateur autorise les lots 2, 3 et 4 avant tout essai sur un vrai téléphone, **risque accepté** : stockage sécurisé, SQLite chiffré et WebView ne sont prouvés que sur l'émulateur de la CI ; un défaut trouvé plus tard peut faire reprendre une partie du lot 4. Une PR par lot. Les lots 5 et suivants demandent une nouvelle décision.

## Lot 2 : session longue

### Règles
- **Le web ne change pas** : sans le champ ci-dessous, `POST /api/auth/login` répond octet pour octet comme avant, avec un jeton de 7 jours.
- **Ouverture** : `POST /api/auth/login` avec `"refresh": true` (booléen strict) ajoute `refreshToken` et `refreshExpiresAt` (ISO 8601) à la réponse. Le jeton d'accès de cette session dure **1 heure** au lieu de 7 jours : il ne se révoque pas, la session oui. Même chemin que le web, donc même limite de tentatives.
- **Renouvellement** : `POST /api/auth/refresh` `{"refreshToken"}`, sans en-tête `Authorization`, rend `token`, `refreshToken`, `refreshExpiresAt`, `user`. Le jeton présenté est remplacé (rotation). Tout refus : 401 `{"code":401,"message":"Invalid refresh token"}`, même réponse pour inconnu, expiré, révoqué ou mal formé.
- **Durée** : 60 jours sans utilisation, et 365 jours au plus depuis la connexion. HYPOTHÈSE : le plafond de 365 jours n'a pas été demandé.
- **Réponse perdue** (réseau mobile) : représenter le jeton précédent est admis **tant que son remplaçant n'a jamais servi** ; ce remplaçant est alors annulé et un autre est rendu. Dans tous les autres cas, un jeton déjà remplacé ou annulé trahit une copie : toute la session est révoquée.
- **Révocation** : `POST /api/auth/logout` `{"refreshToken"}` répond toujours 204 et révoque la session ; changer ou réinitialiser le mot de passe révoque **toutes** les sessions du compte, dans la même transaction. Le jeton d'accès déjà émis vit encore 1 heure au plus.
- **Stockage** : 256 bits aléatoires ; seule l'empreinte SHA-256 est en base, dans le schéma `identity`. Jamais dans un journal, une URL ni un message d'erreur. Lignes expirées ou révoquées purgées après 30 jours. Aucun nom d'appareil ni adresse IP gardé.

### Scénarios
| Id | Priorité | Étant donné / Quand / Alors | Validation (pôle) |
|---|---|---|---|
| SC-MOB-020 | critique | Étant donné une connexion sans `refresh`, ou avec une valeur autre que `true`, quand elle réussit ou échoue, alors réponse, en-têtes et durée du jeton sont ceux d'avant et rien n'est écrit en base | API (backend) |
| SC-MOB-021 | critique | Étant donné `refresh: true`, quand la connexion réussit, alors jeton d'accès d'1 heure, jeton de rafraîchissement et échéance sont rendus ; seule l'empreinte est en base | API, intégration (backend) |
| SC-MOB-022 | critique | Étant donné un jeton valable, quand il est renouvelé, alors un nouveau couple est rendu avec le profil à jour (e-mail changé compris) et l'échéance repart pour 60 jours, sans dépasser 365 jours depuis la connexion | unitaire, API (backend) |
| SC-MOB-023 | critique | Étant donné une réponse de renouvellement perdue, quand l'ancien jeton est représenté et que son remplaçant n'a jamais servi, alors la session continue et ce remplaçant ne vaut plus rien | intégration (backend) |
| SC-MOB-024 | critique | Étant donné un jeton remplacé dont le remplaçant a servi, ou un remplaçant annulé, quand il est présenté, alors 401 et toute la session est révoquée, y compris pour deux demandes simultanées ; les autres sessions du compte continuent | sécurité, concurrence (backend) |
| SC-MOB-025 | critique | Étant donné plusieurs sessions, quand le mot de passe est changé ou réinitialisé, alors aucune ne se renouvelle, même si un renouvellement est en cours au même instant | sécurité, concurrence (backend) |
| SC-MOB-026 | important | Étant donné une déconnexion, quand `logout` est appelé avec un jeton valable, inconnu ou illisible, alors 204 sans rien révéler ; le jeton valable et sa session ne valent plus rien | API (backend) |
| SC-MOB-027 | critique | Étant donné un jeton de rafraîchissement, quand il est envoyé en `Authorization`, ou un jeton d'accès à `/refresh`, alors 401 ; corps absent, trop gros, non JSON, champs répétés ou de mauvais type : 401 ou 4xx, jamais 500 ni écriture | sécurité (backend) |
| SC-MOB-028 | important | Étant donné des sessions finies depuis 30 jours, quand la purge passe, alors elles disparaissent, et aucune session vivante | intégration (backend) |
| SC-MOB-029 | critique | Étant donné l'application, quand le jeton d'accès expire ou est refusé, alors un seul renouvellement part même pour dix requêtes simultanées, les requêtes sont rejouées, et le nouveau jeton est gardé avant d'être utilisé ; serveur injoignable ou 5xx : la session est conservée ; 401 de `/refresh` : reconnexion demandée sans rien effacer | unitaire (frontend) |

## Lot 3 : copie d'un tableau

### Règles
- `GET /api/boards/{id}/snapshot` : `{"board": <réponse de GET /api/boards/{id}>, "cards": [<réponse de GET /api/cards/{id}>, …]}`. Cartes ni archivées ni à la corbeille, dans des listes non archivées, ordre des listes puis des positions. Mêmes champs et mêmes valeurs que les deux routes existantes.
- **Droits** : ceux de `GET /api/boards/{id}`, mêmes réponses 401, 403 et 404 ; l'accès est contrôlé **avant** la comparaison d'`ETag`.
- **`ETag`** : change dès qu'un octet de la réponse change. `If-None-Match` est comparé en mode faible, car nginx affaiblit l'`ETag` (`W/`) en compressant ; 304 sans corps. `Cache-Control: private, no-cache`.
- **Cohérence** : une seule lecture transactionnelle, nombre de requêtes SQL indépendant du nombre de cartes. Objectif : moins de 2 s pour 2 000 cartes et 10 000 commentaires, sans dépasser la mémoire de `board` en production.
- **Bornes** (B-ADR-19) : deux copies à la fois et vingt en attente 10 s au plus, puis 503 avec `Retry-After`, à réessayer ; plus de 32 Mio de données ou de 64 Mio de JSON, 422, à ne pas réessayer. Dans les deux cas, l'application garde sa copie locale.

### Scénarios
| Id | Priorité | Étant donné / Quand / Alors | Validation (pôle) |
|---|---|---|---|
| SC-MOB-030 | critique | Étant donné un tableau complet, quand un membre demande la copie, alors chaque partie est identique à `GET /api/boards/{id}` et `GET /api/cards/{id}` | API, contrat (backend) |
| SC-MOB-031 | critique | Étant donné un non-membre, un membre retiré, un tableau absent ou à la corbeille, un jeton absent ou faux, quand la copie est demandée, même avec le bon `ETag`, alors même refus que `GET /api/boards/{id}` et jamais 304 | sécurité (backend) |
| SC-MOB-032 | critique | Étant donné un `ETag` reçu, quand rien n'a changé, alors 304 sans corps, `ETag` fort ou faible, seul ou en liste ; quand une carte, un commentaire, une checklist, une étiquette, un champ, un membre, une pièce jointe ou un nom change ou disparaît, alors 200 et un autre `ETag` | API (backend) |
| SC-MOB-033 | important | Étant donné des cartes archivées, à la corbeille, ou dans une liste archivée, quand la copie est demandée, alors elles n'y sont pas | API (backend) |
| SC-MOB-034 | important | Étant donné un grand tableau, quand plusieurs copies sont demandées à la fois, alors le nombre de requêtes SQL reste constant, les délais et la mémoire tiennent | intégration, charge en CI (backend) |
| SC-MOB-035 | critique | Étant donné nginx et la gateway, quand l'application demande la copie, alors elle arrive à board, compressée, et `ETag`, `If-None-Match` et 304 traversent, CORS compris | routage (backend, DevOps) |

## Lot 4 : lecture hors ligne

### Règles
- Les écrans lisent **toujours** la base locale ; la synchronisation la met à jour. **Aucune écriture** sur les tableaux dans ce lot, en ligne ou non.
- Écrans : connexion ; mes tableaux (favoris d'abord) ; tableau (listes à balayer, recherche locale) ; carte en lecture (description, checklist, commentaires, étiquettes, membres, champs, pièces jointes) ; réglages (compte, dernière synchronisation, espace occupé, déconnexion, preuve du chiffrement). La page de contrôle du lot 0 disparaît ; sa preuve reste exécutable en release.
- **Synchronisation** : à l'ouverture, au retour au premier plan, au retour du réseau, par tirage, et toutes les 2 minutes au premier plan pour le tableau ouvert. Copie conditionnelle (`ETag`), remplacement en une transaction. Un 403 ou 404 efface la copie du tableau et ses fichiers ; un tableau absent de la liste aussi ; une panne n'efface jamais rien.
- **Fichiers** : miniatures et couvertures téléchargées d'elles-mêmes ; pièces jointes à la demande (« Garder hors ligne »), 25 Mo par fichier et 500 Mo au total, miniatures comprises : les miniatures les plus anciennes partent d'abord, un fichier gardé volontairement n'est jamais effacé en silence. Stockage privé de l'application. Ouverture par une autre application du téléphone (PDF, Office), sans jeton dans l'adresse.
- **Session** : la session longue du lot 2 ; hors ligne, tout reste lisible même jeton expiré. Session refusée : bandeau « Reconnectez-vous », données lisibles. Se reconnecter avec un **autre** compte efface d'abord les données du précédent. Déconnexion volontaire : base, clé, fichiers et jetons effacés, même hors ligne.
- **Base illisible** (clé perdue, fichier abîmé) : proposer de l'effacer et de resynchroniser, jamais d'écran bloqué.
- **Essai dans le navigateur** : toujours utilisable, données en mémoire ; les fichiers gardés hors ligne y sont « non disponibles ici ».

### Scénarios
| Id | Priorité | Étant donné / Quand / Alors | Validation (pôle) |
|---|---|---|---|
| SC-MOB-040 | critique | Étant donné des tableaux synchronisés, quand le réseau est coupé et l'application relancée, alors tableaux, cartes et commentaires s'affichent, avec l'heure de la dernière synchronisation | Maestro en mode avion (frontend) |
| SC-MOB-041 | critique | Étant donné une copie locale, quand le serveur répond 200, 304, 403, 404, 401, 5xx, ne répond pas ou coupe au milieu, alors seule une réponse 200 complète remplace, seuls 403 et 404 effacent ce tableau, le reste ne touche à rien | unitaire (frontend) |
| SC-MOB-042 | critique | Étant donné une synchronisation interrompue (application tuée, disque plein), quand l'application redémarre, alors l'ancienne copie est entière | unitaire (frontend) |
| SC-MOB-043 | critique | Étant donné un autre compte ou une déconnexion, quand il se connecte ou qu'elle est confirmée, alors il ne reste ni donnée, ni fichier, ni jeton du précédent, même hors ligne ou si l'application est tuée pendant l'effacement | unitaire, Maestro (frontend) |
| SC-MOB-044 | critique | Étant donné du texte riche hostile venu du serveur ou de la base, quand il s'affiche, alors aucun script ni adresse dangereuse ; un lien externe s'ouvre hors de l'application | sécurité (frontend) |
| SC-MOB-045 | important | Étant donné les plafonds, quand un fichier de plus de 25 Mo est demandé ou que 500 Mo sont atteints, alors message clair, aucune perte silencieuse, aucun fichier partiel gardé | unitaire (frontend) |
| SC-MOB-046 | important | Étant donné une pièce jointe gardée, quand on l'ouvre hors ligne, alors elle s'ouvre, dans l'application pour une image, ailleurs pour les autres | unitaire, Maestro (frontend) |
| SC-MOB-047 | critique | Étant donné une base illisible, quand l'application s'ouvre, alors elle propose d'effacer et de resynchroniser, sans perdre la session | unitaire (frontend) |
| SC-MOB-048 | important | Étant donné chaque écran, quand il est vide, en chargement, hors ligne ou en erreur, alors un état lisible s'affiche ; lecteur d'écran et gros caractères restent utilisables | unitaire, accessibilité (frontend) |
| SC-MOB-049 | important | Étant donné `npm run mobile:serve`, quand on se connecte, alors tableaux et cartes se lisent et rien n'est gardé par le navigateur | Playwright (frontend) |
| SC-MOB-050 | critique | Étant donné la build release, quand elle a synchronisé, alors la base et ses journaux ne contiennent aucun texte en clair, et les fichiers sont dans le stockage privé, exclus de la sauvegarde Android | Maestro, contrôle CI (frontend, DevOps) |
| SC-MOB-051 | important | Étant donné un tableau de 2 000 cartes, quand on l'ouvre et le fait défiler, alors l'affichage vient de la base locale, sans charger toutes les cartes à l'écran | unitaire, mesure sur émulateur (frontend) |
