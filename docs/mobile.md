# Application mobile (Android) : construire, installer, essayer

Lot 4 : connexion, « Mes tableaux », tableau, carte et « Réglages », en lecture seule et lisibles hors ligne.  
Pour un essai rapide sans téléphone : §9, « Essayer dans le navigateur ». Spécification : `docs/specs/application-mobile.md`.
Code : `frontend/projects/mobile`. Toutes les commandes partent de `frontend/`, sauf mention contraire.

> **Pas encore essayée sur un vrai téléphone** (31/12/2026) : seul l'émulateur de la CI l'a fait. Aucun lot suivant avant
> cet essai (§3 et §4), sauf décision de l'utilisateur.
> Exception décidée par l'utilisateur le 01/01/2027, risque accepté : lots 2, 3 et 4.

> **Le port 8080 est la pile locale de l'utilisateur.** L'application debug s'y connecte : n'utiliser qu'un compte
> de test, et ne rien redémarrer ni modifier sur cette pile pour les essais. « production » désigne ci-dessous la
> configuration de build Angular (`ng run mobile:build:production`) : aucune commande Docker n'est à lancer.

## 1. Prérequis

| Outil | Version |
|---|---|
| Node | 24, au moins 24.15 (`nvm use`, fichier `frontend/.nvmrc`) |
| JDK | 17 pour lancer Gradle (`JAVA_HOME`) et 21 installé aussi (toolchain de compilation) |
| SDK Android (`ANDROID_HOME`) | plateforme `android-37.1` ; build-tools `36.0.0` (AGP 9.4.1) et `37.0.0` (contrôle de l'APK) ; platform-tools (`adb`) |

```bash
export ANDROID_HOME=$HOME/Library/Android/sdk
export JAVA_HOME=/Library/Java/JavaVirtualMachines/zulu-17.jdk/Contents/Home
export PATH=$ANDROID_HOME/platform-tools:$PATH
npm ci
```

Gradle ne télécharge ni composant du SDK ni JDK : un composant absent fait échouer la construction.

Les tableaux exigent un serveur qui a les lots 2 (session longue) et 3 (copie d'un tableau). Sur un serveur plus
ancien, la connexion marche et un message demande la mise à jour du serveur.

Côté serveur, la gateway doit inclure les en-têtes CORS du lot 0 (SC-MOB-001 et 002). Sans eux, la connexion
depuis le téléphone affiche « Serveur injoignable ».

## 2. Construire

```bash
npm run mobile:debug     # android/app/build/outputs/apk/debug/app-debug.apk
npm run mobile:release   # android/app/build/outputs/apk/release/app-release.apk
```

(chemins relatifs à `projects/mobile/`).

| | debug | release |
|---|---|---|
| Adresse du serveur | `http://localhost:8080` | aucune |
| HTTP en clair | vers `localhost` seulement | interdit |
| Débogage de la webview | oui | non |
| R8 | non | oui |
| Usage | connexion au serveur local | contrôle de la base chiffrée, ou usage réel avec une adresse HTTPS |

Les deux ont le même identifiant `com.taskora.app` et la même signature de debug : **installer l'une remplace
l'autre**, et les données de l'application sont conservées. La clé de distribution reste à créer : ne publier
aucun de ces APK.

Une troisième version, `essai`, ne sert qu'à la CI : la release elle-même (R8, non débogable), autorisée en plus à
joindre le serveur factice sur `http://localhost`. Le contrôle de la release la refuse.

### Changer l'adresse du serveur

Elle est fixée à la construction, sans barre finale. `https://` est accepté partout ; `http://` seulement vers
`localhost` et en build debug.

```bash
npx ng run mobile:build:production --define "TASKORA_SERVER_URL='https://taskora.exemple.fr'"
node projects/mobile/scripts/verifier-webdir.mjs dist/mobile/browser && npx cap sync android
(cd projects/mobile/android && ./gradlew -Pandroid.builder.sdkDownload=false assembleRelease)
```

Ne pas utiliser `npm run mobile:release` ensuite sans vouloir revenir à une release sans adresse.

## 3. Installer sur le téléphone

Sur le téléphone : activer les options pour les développeurs, puis le débogage USB ou le débogage sans fil.

**USB**

```bash
adb devices                       # accepter l'empreinte sur le téléphone
adb install -r projects/mobile/android/app/build/outputs/apk/debug/app-debug.apk
adb reverse tcp:8080 tcp:8080
```

**Débogage sans fil** (même réseau Wi-Fi). « Associer l'appareil avec un code » affiche une adresse, un port
d'association et un code ; l'écran « Débogage sans fil » affiche un **autre** port pour la connexion.

```bash
adb pair IP:PORT_ASSOCIATION      # saisir le code
adb connect IP:PORT_CONNEXION
adb install -r projects/mobile/android/app/build/outputs/apk/debug/app-debug.apk
adb reverse tcp:8080 tcp:8080
```

`adb reverse` est à refaire après chaque rebranchement, reconnexion ou redémarrage du téléphone. Il fait de
`localhost:8080` du téléphone le port 8080 du Mac : rien n'est exposé sur le réseau.

## 4. Essais, scénario par scénario

Créer d'abord un compte de test avec l'application web.

**SC-MOB-005, connexion (debug).**
1. `adb reverse tcp:8080 tcp:8080`, ouvrir Taskora : la page « Connexion » s'affiche.
2. Se connecter : « Mes tableaux » s'affiche. « Réglages » (en haut) montre le nom, « Jeton présent dans le stockage
   sécurisé » et « Compte vérifié auprès du serveur ».
3. Fermer l'application (la retirer des applications récentes), la rouvrir : « Mes tableaux » s'affiche sans
   ressaisie.

**SC-MOB-006, erreurs (debug, déconnecté).**
1. Mauvais mot de passe : « E-mail ou mot de passe incorrect. », l'e-mail reste saisi.
2. `adb reverse --remove tcp:8080`, puis « Se connecter » : « Serveur injoignable. Vérifiez la connexion, puis
   réessayez. » Rétablir avec `adb reverse tcp:8080 tcp:8080`.
3. Limite de connexion : elle n'est visible que si elle est active sur le serveur (10 échecs en 15 minutes pour un
   e-mail). Elle bloque alors ce compte pendant ce délai.

**SC-MOB-007, base chiffrée (release).**
1. Installer la release, ouvrir « Réglages » (depuis la connexion ou « Mes tableaux »), partie « Chiffrement de la base ».
2. « Écrire et relire » : « Valeur retrouvée : TK-… », « Fichier sans en-tête SQLite en clair : oui »,
   « Ouverture refusée sans la clé : oui ». « non prouvé » n'est pas un succès.
3. Noter la valeur, fermer l'application, la rouvrir, revenir sur la page : même valeur, mêmes « oui ».
4. « Serveur : non configuré » est normal en release.

**SC-MOB-008, APK release.** Sur le Mac, sans téléphone :

```bash
bash projects/mobile/scripts/verifier-apk-release.sh projects/mobile/android/app/build/outputs/apk/release/app-release.apk
```

Attendu : `VERT`. Le même script sur l'APK debug doit être `ROUGE` (débogable, HTTP en clair).

**SC-MOB-009, déconnexion.**
1. « Réglages », « Se déconnecter », puis « Annuler » : rien ne change.
2. « Se déconnecter » et confirmer : retour à la connexion. Après fermeture et réouverture, la connexion est
   toujours demandée.
3. « Réglages » : « Aucune valeur enregistrée » (base effacée).

**SC-MOB-040 et 046, hors ligne.**
1. Connecté, attendre « Synchronisé aujourd'hui à … ». Ouvrir une carte, « Garder hors ligne » sur une image et un PDF.
2. Passer le téléphone en mode avion, fermer l'application, la rouvrir : « Hors ligne. Données synchronisées
   aujourd'hui à … » ; tableaux, cartes et commentaires se lisent.
3. Ouvrir l'image (dans l'application) puis le PDF (dans une autre application du téléphone).
4. Bouton retour : ferme l'image, puis revient au tableau, puis à la liste.
5. Couper le mode avion : la mise à jour repart seule.

**SC-MOB-043, autre compte.** Se connecter avec un second compte de test : aucun tableau ni fichier du premier.

## 5. Parcours Maestro

Téléphone branché et application installée (`debug` pour 005 et la lecture, `release` pour 007). Les parcours **effacent les
données** de l'application.

```bash
adb reverse tcp:8080 tcp:8080
read -r TASKORA_EMAIL          # compte de test
read -r TASKORA_NAME           # nom affiché de ce compte
read -rs TASKORA_PASSWORD      # ni affiché, ni dans l'historique du shell, ni dans un fichier
maestro test -e TASKORA_EMAIL="$TASKORA_EMAIL" -e TASKORA_NAME="$TASKORA_NAME" \
  -e TASKORA_PASSWORD="$TASKORA_PASSWORD" projects/mobile/maestro/sc-mob-005-connexion.yaml
unset TASKORA_PASSWORD

maestro test projects/mobile/maestro/sc-mob-007-base-chiffree.yaml
```

Maestro lit `TASKORA_NAME` comme une **expression régulière** : précéder d'une barre oblique inverse chacun des
caractères `. * + ? ^ $ { } ( ) | [ ] \` du nom (« Camille (test) » s'écrit `Camille \(test\)`).

Le mot de passe reste visible dans la liste des processus pendant l'exécution, et les journaux de
`~/.maestro/tests` peuvent le contenir : **compte de test seulement**.

Lecture, dans cet ordre : `sc-mob-040-lecture.yaml`, `sc-mob-051-grand-tableau.yaml`, mode avion, puis
`sc-mob-040-hors-ligne.yaml` et `sc-mob-043-deconnexion.yaml`. Ces parcours attendent les données du serveur factice
(`node .github/mobile/serveur-factice.mjs`, réglable par `PORT`), pas celles de la pile locale.

La CI joue tous les parcours sur un émulateur (SC-MOB-007 en release, SC-MOB-005 en debug, la lecture en version
`essai`) et garde les captures d'écran dans l'artefact `mobile-captures` : voir `docs/ci/README.md`, « Application mobile ». L'essai sur téléphone reste à faire.

## 6. Contenu mixte et réseau local : à trancher sur le téléphone

La page de l'application est `https://localhost` et appelle `http://localhost:8080`. `allowMixedContent` n'est pas
activé. D'après les sources (lues le 30/12/2026), l'appel doit passer :

- `http://localhost` est une adresse « potentiellement digne de confiance »
  ([Secure Contexts](https://w3c.github.io/webappsec-secure-contexts/)), donc pas du contenu mixte
  ([Mixed Content](https://w3c.github.io/webappsec-mixed-content/)) ; Chromium décide de même
  ([`mixed_content_checker.cc`](https://chromium.googlesource.com/chromium/src/+/main/third_party/blink/renderer/core/loader/mixed_content_checker.cc),
  `IsInsecureUrl`). Le réglage de Capacitor (`MIXED_CONTENT_ALWAYS_ALLOW`, seulement avec `allowMixedContent`) n'est
  donc pas nécessaire.
- L'autorisation « Local Network Access » de Chrome ne s'applique pas à WebView, qui l'accorde d'office
  ([`aw_permission_manager.cc`](https://chromium.googlesource.com/chromium/src/+/main/android_webview/browser/aw_permission_manager.cc)).
- La [protection du réseau local d'Android 17](https://developer.android.com/privacy-and-security/local-network-permission)
  vise les adresses du réseau local ; la page ne dit rien de la boucle locale (`localhost`).

Ces sources décrivent la version en développement de Chromium, pas forcément la WebView du téléphone. **La preuve
est à faire** : installer la debug, ouvrir `chrome://inspect/#devices` dans Chrome sur le Mac, « inspect » sous
`com.taskora.app`, onglets Console et Network, puis tenter une connexion.

| Ce qu'on voit | Cause probable |
|---|---|
| `OPTIONS` puis `POST /api/auth/login`, statut 200 | tout passe : pas de contenu mixte à autoriser |
| `Mixed Content: … requested an insecure … This request has been blocked` | contenu mixte bloqué : le signaler, ne rien activer sans décision |
| message citant `loopback` ou `local network` et une permission refusée | Local Network Access |
| `blocked by CORS policy` (souvent sur le pré-contrôle) | gateway sans les en-têtes CORS du lot 0 |
| `net::ERR_CLEARTEXT_NOT_PERMITTED` | APK sans la configuration réseau de debug |
| `net::ERR_CONNECTION_REFUSED` | `adb reverse` absent ou pile arrêtée |

## 7. Base chiffrée : comment la preuve est obtenue

- Clé de 32 octets aléatoires, dans le stockage sécurisé (Keystore) ; le plugin SQLite en garde une copie chiffrée.
- « Sans en-tête SQLite en clair » : les 16 premiers octets du fichier. La webview ne peut pas les lire (le serveur
  local de Capacitor ne sert pas `databases/`) : un petit plugin de l'application, `DatabaseHeaderPlugin.java`, les
  lit, dans ce seul dossier. Il faudra son équivalent sur iOS.
- `DatabaseHeaderPlugin` est un plugin local Android. Il reste au lot 4 : la preuve doit rester jouable en release, et il
  efface aussi le fichier d'une base devenue illisible.
- « Ouverture refusée sans la clé » : `isDatabaseEncrypted` du plugin SQLite, qui tente une ouverture sans clé.

### Ce que le téléphone garde

| Donnée | Où | Protection |
|---|---|---|
| Tableaux, cartes, commentaires | base SQLite | SQLCipher |
| Jetons et clé de la base | stockage sécurisé | Keystore |
| Miniatures et fichiers gardés hors ligne | `files/taskora/`, stockage privé | bac à sable d'Android seulement, **non chiffrés par l'application** |
| Réponses de l'API | nulle part | `no-store` : le cache de la webview serait en clair |

Rien n'entre dans la sauvegarde Android. Une autre application ne reçoit qu'un fichier gardé volontairement
(`taskora/kept/`), en lecture et au moment de l'ouverture. La déconnexion pose d'abord une marque d'effacement : si
l'application est tuée au milieu, l'effacement se termine au démarrage suivant.

## 8. Dépannage

| Problème | Que faire |
|---|---|
| `SDK location not found` | définir `ANDROID_HOME` |
| échec sur une plateforme ou des build-tools absents | les installer avec le gestionnaire SDK d'Android Studio |
| `No matching toolchains found` | installer un JDK 21 |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | APK signé avec une autre clé (autre machine) : `adb uninstall com.taskora.app`, qui efface les données |
| `unauthorized` dans `adb devices` | accepter l'empreinte sur le téléphone |
| « Les données locales du compte précédent n’ont pas pu être effacées. » | réessayer ; si le message persiste, effacer les données de l'application (réglages Android) |
| « Le serveur doit être mis à jour pour envoyer les tableaux à l’application » | serveur sans les lots 2 et 3 : le mettre à jour |
| « Reconnectez-vous pour mettre à jour vos tableaux » | session expirée ou révoquée : se reconnecter avec le même compte garde les données |
| « Les données de ce téléphone n’ont pas pu être lues. » | accepter l'effacement : les tableaux reviennent du serveur, la session est gardée |
| « La base locale est indisponible. » | effacer les données de l'application (réglages Android), puis recommencer ; noter les étapes |
| « Connexion impossible ici : … absent d’un navigateur. » | version pour téléphone ouverte dans un navigateur : utiliser `npm run mobile:serve` (§9) |
| `ROUGE : mode essai navigateur, jamais dans un APK` | `dist/mobile` contient la version navigateur : relancer `npm run mobile:debug` ou `mobile:release` |
| Aucun détail dans `logcat` sur les plugins | voulu (`loggingBehavior: 'none'`) : la journalisation exposerait le jeton et la clé |

## 9. Essayer dans le navigateur

Pour voir les écrans et la connexion sans téléphone. Depuis la racine d'un dépôt fraîchement cloné, la pile locale
étant démarrée sur `http://localhost:8080` :

```bash
cd frontend
nvm use                  # Node 24.23.0
npm ci
npm run mobile:serve     # http://localhost:8110, sur cette machine seulement ; Ctrl-C pour arrêter
```

Autre port : `npm run mobile:serve -- --port=8111`. Autre serveur, sur cette machine seulement :
`TASKORA_PROXY=http://localhost:18080 npm run mobile:serve`.

**Avec `ionic serve`.** `ionic.config.json` est prêt : `ionic serve --project mobile` lance la même chose
(`ng run mobile:serve`), sur le premier port libre à partir de 8100, et ouvre le navigateur (`--no-open` pour l'éviter).
La CLI Ionic n'est pas installée par le projet : 6 vulnérabilités dont 1 critique, sans correctif publié. Sans CLI
déjà présente, `npx --yes @ionic/cli@7.2.1 serve --project mobile` la télécharge dans le cache de npm. Ne pas taper
`npx ionic`, qui télécharge un ancien paquet.

**Ce qu'on doit voir**
1. Un bandeau brun en haut de chaque page : « Mode essai navigateur : données non chiffrées, non conservées ».
2. « Connexion » ; après connexion, « Mes tableaux », favoris d'abord, puis un tableau (listes à balayer, recherche) et
   une carte. Aucune écriture n'est possible. Les fichiers gardés hors ligne sont « non disponibles ici ».
3. « Réglages » : nom, e-mail, « Jeton en mémoire seulement, sans stockage sécurisé » ; « Fichier sans en-tête SQLite en clair : non vérifiable ici », « Ouverture refusée sans la
   clé : non vérifiable ici », « Serveur : joignable ».
4. Recharger la page : retour à « Connexion ». C'est voulu, rien n'est écrit sur le disque.

**Le proxy de développement** transmet `/api` et `/uploads` à la pile locale : l'application appelle sa propre
adresse, le CORS n'intervient pas.
- `Origin: http://localhost:8110` arrive à la gateway, qui ne refuse pas une origine inconnue (SC-MOB-003).
- `/uploads/…` répond par une redirection vers une adresse signée du stockage. Une image ou un lien la suit. Une lecture
  par script (`fetch`) serait bloquée si le CORS du stockage n'autorise pas `http://localhost:8110`. Le proxy suit donc
  lui-même la redirection. Essayé avec le serveur factice seulement, pas avec un vrai stockage S3.
- La CSP du web est posée par nginx : elle ne s'applique pas ici. L'application a la sienne, dans son `index.html`.

**Ce qui ne peut PAS être vérifié ainsi**, et reste à voir sur un téléphone : chiffrement SQLite ; Keystore ; R8 et version
release ; HTTP en clair d'Android ; CORS réel de `https://localhost` ; cycle de vie de l'application et bouton retour ; mode
avion et coupures réseau ; performances ; WebView, clavier et encoches du téléphone.

**Tests automatiques** : `npm run mobile:e2e` (une fois `npx playwright install chromium` fait) joue ce mode contre le
serveur factice de la CI, sur les ports 8119 et 18080, jamais contre la pile locale.
