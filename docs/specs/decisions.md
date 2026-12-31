# Décisions de l'utilisateur

## 2026-11-26 : phase 1 (identity-service)
Les recommandations de Paul sont validées par l'utilisateur.

| Réf. | Décision |
|---|---|
| U1 | **B** : schéma propre `identity`, reprise des données existantes, projection dans la même transaction vers `taskora.user` (lue par Symfony pendant la cohabitation). |
| U2 | **a** : appel interne synchrone à un endpoint Symfony transitoire (`POST /internal/invitations/claim`, réseau interne, secret partagé), rejoué via l'outbox. `UserRegistered` est aussi publié dans l'outbox. Pas de RabbitMQ en phase 1. |
| U3 | Compatibilité stricte en phase 1 : E9 (limitation des tentatives de connexion) et E10 (révocation des jetons) ne sont pas traités maintenant. E9 sera traité avec la gateway. |
| U4 | Bascule avec coupure des écritures de moins de 5 minutes, annoncée. |
| E1 | Un non-membre reçoit **404** au lieu de 403, sur tous les services migrés. Le backend Symfony reste en 403 jusqu'à la migration de board-service. |
| E4 | Règle métier **confirmée** : tout membre peut modifier le tableau, ses listes, étiquettes et champs personnalisés. |
| E14 | **Corrigé** dans le backend Symfony : après un import Trello, `card_seq` vaut le plus grand numéro réellement attribué. |

## 2026-11-27 : latence et bascule d'identity-service

| Réf. | Décision |
|---|---|
| U5 | Les critères de latence L1 à L4 (PERF-IDENT-1) ne bloquent plus la bascule : « Tant que ça fonctionne, on règlera les mesures plus tard. » Ils deviennent un suivi après la bascule. L5 (aucune 5xx) reste exigé. Risque accepté : p95 de bout en bout non prouvé ; parades : `BcryptLatencyIT` en CI, retour arrière en ~1 s. Détail : [sortie de phase 1](../reviews/2026-11-27-identity-phase1-exit-paul.md). |

## 2026-11-27 : phase 3 (board-service)
Toutes les recommandations de Paul (`phase-3-board-service.md` §6) sont validées par l'utilisateur : « Comme Paul recommande ».

| Réf. | Décision |
|---|---|
| U6 | **A** : tables partagées en place dans `taskora` pendant la cohabitation ; tables techniques de board-service dans un schéma `board`. Le déplacement des tables se fait à la fin de la cohabitation. |
| U7 | **a** : outbox + endpoints internes transitoires de Symfony pour notifications, push et fichiers. Pas de RabbitMQ en phase 3. |
| U8 | **a** : `BoardAccess` de Symfony passe en 404 (messages du §5.3) à la bascule de T1. |
| U9 | **a** : bascule de chaque tranche sans gel des écritures (commutation nginx), hors heures de pointe, annoncée. |
| E22 | **Corrigé** : type JSON inattendu → 400 (`Le champ "<nom>" doit être une chaîne de caractères.`, `Le champ "ids" doit être un tableau.`, `Couleur invalide.`). |
| E23 | **Corrigé** : booléen JSON exigé → sinon 400 `Le champ "<nom>" doit être un booléen.` |
| E8 | **Corrigé** (étendu aux champs de type date) : 400 `Date invalide.` sans modification. |
| E24 | **Conservé** en phase 3 (rôle d'invitation non mémorisé) ; à reprendre plus tard. |
| E25 | **Corrigé** : position = max + 1, tri par `position, id`. |
| E26 | **Corrigé** : aucune entrée d'historique si la valeur normalisée est identique. |
| E27 | **Corrigé** : liste inexistante, d'un autre tableau ou inaccessible → 404 `Ressource introuvable.` ; liste archivée du même tableau → 400 inchangé. |
| E28 | **Corrigé** : réponses identiques (assignation → 400 `Cet utilisateur n'est pas membre du tableau.` ; membres → 404 `Membre introuvable.` ; invitation → 404 `Ressource introuvable.`). |
| E29 | **Conservé** en phase 3, avec tri `position, id`. |
| E30 | **Conservé** et documenté. |
| E31 | **Corrigé** dans board-service : `card.due_date` lu et écrit en UTC (à confirmer d'abord par un test miroir). |
| E32 | **Corrigé** : notification `card_due` seulement si la date change. |
| E2 | **Corrigé** dans board-service : 403. |
| E12 | **Corrigé** : 404 `{"error":"Ressource introuvable."}` pour toute route du périmètre. |
| E13 | **Conservé** en phase 3. |

## 2026-11-27 : phase 3, points soulevés par BackAli (étape 2)
Toutes les recommandations sont validées par l'utilisateur : « Comme recommandé ».

| Réf. | Décision |
|---|---|
| U10 | **B-ADR-6 accepté** : un commentaire contenant un fichier inconnu reçoit **503** et rien n'est écrit si le stockage Symfony ne répond pas (divergence voulue ; SC-COMMENT-013 à ajuster par Paul avant T4). |
| U11 | **Mesure `board-facts.sql` (F0–F13)** sur la base réelle : lancée par Manuel **avec l'accord explicite de l'utilisateur au moment de la lancer**, après la démo client, avant la répétition RB0 de T1 (puis avant T2). Agrégats seulement, session en lecture seule. |
| U12 | **Secrets internes séparés par appelant dès la phase 3** (pas de secret unique partagé) : chaque endpoint interne n'accepte que le secret de son appelant. |
| U13 | **E16 étendu à board-service** : un corps JSON qui n'est pas un objet (ex. `[]`) → 400, comme dans identity. |

## 2026-12-01 : répétition du retour arrière de T1 (écart B1)

| Réf. | Décision |
|---|---|
| U14 | **Adresse fixe pour le claim des invitations.** identity-service appelle toujours la même adresse interne ; nginx l'achemine vers Symfony ou board-service et la commute **en même temps** que les autres routes de T1. identity n'est plus jamais redémarré lors d'une bascule ou d'un retour arrière de T1 (L5 : 0 × 5xx). Symfony et board-service acceptent tous deux le **secret d'identity** pour cet endpoint : U12 reste respecté (un secret par appelant ; ici l'appelant est le même, deux destinataires le connaissent). Source : [répétition du 01/12](../reviews/2026-12-01-board-t1-rollback-rehearsal.md), écart B1. |
| U15 | **Coupure unique d'identity acceptée** : pour que identity-service prenne l'adresse fixe d'U14 (`INVITATION_CLAIM_URL` = `http://web:8088`, secret d'identity), il est recréé **une seule fois** en exploitation, coupure d'environ 7 s (connexion et inscription). Conditions : dans le même déploiement que l'image d'identity, **annoncée**, hors heures de pointe, après `api` puis `web` (ordre de l'avenant §14). Ce n'est ni une bascule ni un retour arrière : L5 s'applique ensuite à toutes les commutations de T1.<br>**Constat du 07/12/2026 (Paul)** : la recréation a eu lieu une fois, mais la coupure a duré **≈ 12 s** avec **31 × 502 sur 39 sondes** de `/api/auth/login`, sans annonce. Acceptation a posteriori soumise à l'utilisateur ([compte rendu du 07/12](../reviews/2026-12-07-bascule-identity-t1.md) §10, D2). |
| U16 | **Écart E1 accepté pour T1** (option a, [avis de Paul](../reviews/2026-12-01-board-t1-exit-paul.md)) : micro-coupure de `web` de 1 à 3 s sans réponse et sans 5xx à chaque commutation de T1 (3,0 s mesurées une fois en RB2 pour un seuil de 2,0 s). Le seuil de 2,0 s reste inchangé pour la suite. Conditions de la bascule réelle : sondes mesurant la coupure ; au-delà de 5 s ou dès une 5xx, aucune nouvelle commutation sans analyse. Le lot « rechargement nginx sans recréation » (N2 + m1) est fait après la bascule de T1 et ses 48 h, avant la répétition de T2. |
| U17 | **Une seule fenêtre annoncée** pour le déploiement du lot U14 en exploitation (ordre `api`, `web`, puis identity, coupure unique U15) **et** la bascule de T1 ; la bascule n'a lieu que si les contrôles du déploiement sont verts. Date et environnement cible : à fixer.<br>**État au 07/12/2026 (Paul)** : fenêtre **fixée par l'utilisateur, sans annonce**, le 07/12/2026 ; environnement cible = pile Docker locale `taskora` du Mac de l'utilisateur, désignée par lui. Lot U14 déployé puis T1 basculée (06:24 UTC) après des contrôles du déploiement verts. Surveillance de 48 h **en cours**. Écarts : [compte rendu du 07/12](../reviews/2026-12-07-bascule-identity-t1.md) §8. |

## 2026-12-01 : validateur e-mail (correctif A1)

| Réf. | Décision |
|---|---|
| U18 | **Écart M1 accepté** (divergence voulue, ADR A16 bis) : identity-service et board-service acceptent les adresses entre guillemets répétés que Symfony refuse à cause de la limite `pcre.backtrack_limit` de PCRE (ex. `"a"."a"."a"."a"."a"."a"."a"."a"@exemple.test`), au lieu de réintroduire un calcul exponentiel (faille A1). Aucun risque de sécurité ; réversible. Source : [relecture de fa493a2](../reviews/2026-12-01-board-post-review-fa493a2.md), [revue A1](../reviews/2026-12-01-identity-a1-redos.md). |

## 2026-11-26 : écarts corrigés dans identity-service (au lieu d'être reproduits)
Décision de l'utilisateur : **corriger** ces écarts dans identity-service. Le backend Symfony n'est pas modifié. Les tests `compat` excluent ces cas, qui sont des divergences voulues.

| Réf. | Comportement Symfony | Comportement identity-service |
|---|---|---|
| E15 | Mot de passe de plus de 4096 octets à l'inscription ou dans `newPassword` → 500 | **400** `{"error":"Le mot de passe ne doit pas dépasser 4096 octets."}`. À la connexion, la réponse reste 401 (identifiants invalides). |
| E16 | Corps `[]` accepté comme `{}` | `POST /api/auth/register` et `PATCH /api/me` exigent un **objet JSON** ; sinon **400** `{"error":"JSON invalide."}` |
| E17 | Conversions PHP `(string)` : nombre → texte, `true` → `"1"`, `false`/`null` → `""`, tableau → `"Array"` | Un champ présent (`email`, `password`, `name`, `avatarColor`, `currentPassword`, `newPassword`) doit être une **chaîne JSON** ; sinon **400** `{"error":"Le champ \"<nom>\" doit être une chaîne de caractères."}`. Exception pour `PATCH /api/me` : une valeur `null` vaut « absente », comme aujourd'hui. |
| E18 | `avatarColor` invalide ignorée en silence ; `\n` final accepté | `avatarColor` doit correspondre **exactement** à `#RRGGBB` (`\A#[0-9a-fA-F]{6}\z`) ; sinon **400** `{"error":"Couleur d'avatar invalide."}` |

## 2026-11-26 : interprétations de BackAli corrigées
Décision de l'utilisateur : **corriger** les trois points qui reprenaient encore le comportement de Symfony.

| Réf. | Comportement Symfony | Comportement identity-service |
|---|---|---|
| E19 | Connexion : messages anglais de `json_login` (`The key "email" must be provided.`, `… must be a string.`, `Invalid JSON.`) | `POST /api/auth/login` suit les mêmes règles que l'inscription, en français :<br>• corps qui n'est pas un objet JSON → 400 `JSON invalide.` (E16) ;<br>• champ absent → 400 `Le champ "email" est obligatoire.` / `Le champ "password" est obligatoire.` ;<br>• champ qui n'est pas une chaîne, `null` compris → 400 `Le champ "<nom>" doit être une chaîne de caractères.` (E17).<br>Identifiants faux → toujours 401 au format actuel. |
| E20 | Corps vide traité comme `{}` | Un corps vide sur `register`, `login` ou `PATCH /api/me` → 400 `JSON invalide.` |
| E21 | `newPassword: "0"` = « pas de changement » (`empty` de PHP) | Seuls l'absence, `null` et `""` signifient « pas de changement ». Toute autre chaîne, `"0"` compris, est un vrai nouveau mot de passe, soumis aux contrôles habituels (mot de passe actuel, puis longueur). Le front n'envoie `newPassword` que s'il fait au moins 8 caractères. |

## 2026-12-02 : T2 de board-service, propositions de BackAli (décidées les 03/12 et 04/12)

| Réf. | Constat | Proposition BackAli | Décision |
|---|---|---|---|
| P-T2-1 (m3) | Chaîne de requête que Tomcat ne sait pas décoder (pourcentage mal formé, UTF-8 invalide) : board-service répond 400 `{"error":"Paramètre invalide."}` ; PHP la lit sans erreur (Symfony répond vraisemblablement 200). Divergence hors §1.4, non jouée par le miroir | Consigner comme divergence voulue (aucun risque, entrée invalide). Même famille (revue boucle 4, m10) : crochets non encodés (`?cf[1]=b`) ou ligne de requête de plus de ~7,8 Ko → 400 HTML de Tomcat là où Symfony répond 200 ; le front encode `%5B%5D`. Option : `server.tomcat.relaxed-query-chars=[,]` pour aligner les crochets | **U19** (03/12) : m3 **consigné comme divergence voulue** (400 sur une chaîne de requête indécodable). La partie m10 a été tranchée le 04/12 (U22).<br>**U22** (04/12, réponse à Q4 de la [livraison T2](../reviews/2026-12-03-board-t2-livraison-paul.md) §6) : partie m10 **consignée comme divergence voulue**. Pour une requête avec des crochets non encodés (`?cf[1]=b`, `?cf[1][]=b`) ou une ligne de requête de plus de 7,8 Ko environ, board-service (Tomcat) répond 400 (page HTML de Tomcat, pas `{"error":…}`) là où Symfony répond 200. `server.tomcat.relaxed-query-chars` n'est **pas** posé. Le front encode les crochets (`cf%5B…%5D`). Aucun risque de sécurité. Source : [revue boucle 4](../reviews/2026-12-02-board-t2.md) §8, m10. Les 7,8 Ko ont été mesurés lors du rejeu de la revue. La limite de Tomcat n'est pas configurée (défaut 8 Kio) ; elle porte sur la ligne de requête **et** les en-têtes ensemble, donc le seuil baisse quand les en-têtes grossissent. L'accord ne porte que sur ces deux cas ; il ne tranche rien d'autre (ni Q1, Q2, Q3 de la livraison).<br>**Précision (Paul, 08/12/2026, mesure sur une pile jetable)** : « Symfony répond 200 » ne vaut que jusqu'à une certaine taille. FrankenPHP (couche HTTP de l'image `api`, avant PHP) répond 200 jusqu'à 16 000 octets de chaîne de requête et **431** à 24 000 octets. Les tests compat bornent donc leurs sondes `cf[...]` à 4 096 octets (`CustomValueCompatTest`, commit `945bcac`) |
| P-T2-2 (B6) | Symfony : `CardRepository::nextNumber` appelle `setCardSeq($n)` ; au `flush`, Doctrine réécrit `card_seq` en valeur absolue → sous concurrence, `card_seq` **recule** (constaté : 22 pour un plus grand numéro 28). board-service s'en protège (B-ADR-14 points 13 et 16), Symfony reste exposé à des 500 (doublon de numéro) après un retour arrière | Corriger Symfony (retirer `setCardSeq` ou rafraîchir l'entité ; test PHPUnit de concurrence), hors bascule, avant la répétition de T2 | **U20** (03/12) : **Symfony n'est pas corrigé** (il sera retiré ; board-service s'en protège) ; risque de 500 après un retour arrière accepté |
| P-T2-3 (413) | `RawJsonBody` lit le corps entier en mémoire (B-ADR-12, m4) ; Symfony accepte jusqu'à la limite de nginx (105 Mo) | Borner à 2 Mio → 413 `{"error":"Corps de requête trop volumineux."}` (divergence voulue) ; ou conserver le comportement actuel | **U21** (03/12) : borne **reportée après le cutover** (à traiter avec la gateway) ; comportement actuel conservé |

## 2026-12-08 : board-service, recherche des archives (`q` non borné)

| Réf. | Constat | Proposition BackAli | Décision |
|---|---|---|---|
| P-T3-1 (q archives) | Le front coupe `q` de `GET /api/boards/{id}/archived` à 100 points de code (`effectiveKeyword`, PR #26). Symfony ne borne rien (`BoardController.php:187` : `trim` seul ; `CardRepository::archived` : `LIKE '%q%'` sur `title` (255) et `description` (texte), plus `number`). Couper côté serveur ne garde pas la parité : pour `q` de plus de 100 points de code, le motif tronqué est un préfixe, donc il trouve **au moins autant** de cartes que Symfony, parfois plus (titre de 101 à 255 caractères, description) ; `total` et `hasMore` différeraient aussi. Par le front, la requête fait toujours 100 points de code au plus : les deux serveurs répondent pareil | **Ne rien changer côté board-service** (parité Symfony). Le contrat décrit l'absence de borne serveur. La coupe pourra être reprise côté serveur après le retrait de Symfony, ou avec la gateway (même famille que P-T2-3). Seule limite effective : la ligne de requête de Tomcat (U22) | **En attente de Paul** ; aucun code modifié (08/12) |

## 2026-12-08 : attachment-service, décisions de départ de T0 (phase 4)

Décidées par l'utilisateur le 08/12/2026 : recommandations de Paul retenues ([attachment-migration.md §11](../architecture/attachment-migration.md#11-décisions-à-soumettre-à-lutilisateur)). Les autres décisions (D-ATT-4, 6 à 8, 10 à 12) restent ouvertes.

| Réf. | Décision |
|---|---|
| D-ATT-1 | **a** : `taskora.attachment` partagée en place, plus un schéma technique `attachment` |
| D-ATT-2 | **a** : contrôle d'accès par lecture SQL directe, colonne par colonne, pendant la cohabitation ; révise la phrase de l'ADR §2 de backend-hexagonal.md |
| D-ATT-3 | **a** : historique par `INSERT` direct dans `taskora.activity`, dans la même transaction |
| D-ATT-5 | **b** : adresse fixe `web:8088`, une recréation annoncée de board-service pour `STORAGE_INTERNAL_URL`, secret dédié `INTERNAL_SECRET_BOARD_TO_ATTACHMENT` (accepté aussi par Symfony pendant la transition) et clé AWS distincte |
| D-ATT-9 | **a** : écarts tolérés sur le type MIME des fichiers non affichables, la translittération des noms et les octets des miniatures ; extension finale et drapeau `image` toujours identiques |

### Valeurs par défaut de T0 et questions nouvelles (Paul, 09/12/2026) — **à confirmer par l'utilisateur**
Prises pendant le circuit de T0 parce que T0 en dépendait, avec la valeur la plus réversible (A-ATT-10, A-ATT-12 de backend-hexagonal.md ; procès-verbal `docs/reviews/2026-12-09-attachment-t0-recette.md` §4). Aucune n'a d'effet sur l'exploitation : aucune route n'est basculée.

| Réf. | Valeur par défaut retenue | Pourquoi elle est réversible |
|---|---|---|
| D-ATT-7 (renommage, SC-ATTACH-031) | parité stricte avec Symfony, troncature à 255 comprise (DV-8) | si D-ATT-7 = a, la règle corrigée s'ajoute en T2 à côté de la règle de parité, sans réécrire de test T0 |
| D-ATT-4 (calendrier) | aucune bascule ; profil compose `attachment` non activé ; `ATTACHMENT_T1…T4_UPSTREAM` = `api:80` | rien n'est routé |
| Q1, Q2 (pilote, URL publique) | les deux pilotes (`s3`, `local`) et les deux modes de diffusion (301 et 302) livrés, aucune surcouche activée | choix de configuration à P3-T0 |
| Q3 (droits IAM) | `PutObject`, `GetObject`, `DeleteObject` sur le préfixe ; **sans `s3:ListBucket`, un objet absent donne 403 au lieu de 404**, donc « erreur » et non « absent » : à vérifier à P3-T0 | droit ajoutable sans code |
| D-ATT-6, D-ATT-8, E12 | parité (aucune route en T0) | décidées avant T2/T3 |
| D-ATT-12 | échecs de suppression journalisés en `WARN` (nombre et code seulement) | journalisation seule |
| Emplacements 8088 (inspect, release, thumbnail) | reportés à T4 d'attachment (A-ATT-12) : en T0 nginx répond 404 sur ces chemins ; le test U14-T2 de board sera amendé en T4 avec autorisation | aucun appelant en T0 : board appelle Symfony par `SYMFONY_INTERNAL_URL` |
| Espace temporaire | 2 × 105 Mio (2²⁰ octets par Mo), refus de démarrer en dessous ; `ATTACHMENT_UPLOAD_CONCURRENCY` = 4 ; `mem_limit` 1 Gio (pic mesuré ≈ 325 Mio au repos, à remesurer sous charge en T2) | variables de configuration |

Questions **nouvelles**, à trancher avant T2 (non bloquantes pour T0) :
- **Q-T0-1 — type MIME des bureautiques.** Avec Tika 4.2.0 (D-ATT-9 = a), DOCX et XLSX sont détectés `application/x-tika-ooxml` (libmagic : types Office exacts), JSON `text/plain`, MP4 `video/quicktime`. Aucun type affichable n'est touché et la diffusion dépend de l'extension de la clé, mais `mime` est stocké et renvoyé au front à partir de T2. Options : a. accepter l'écart (D-ATT-9 tel quel) ; b. affiner le type par l'extension finale quand Tika rend un type générique (`x-tika-ooxml`, `text/plain`), ce qui rapproche de Symfony sans libmagic. Recommandation de Paul : **b**.
- **Q-T0-2 — heure ambiguë du changement d'heure d'octobre.** Pour `2026-10-25 02:30` (heure locale ambiguë à Paris), l'oracle (Doctrine `datetime_immutable`, utilisé par `Presenter::attachment`) donne **+01:00** ; SC-BOARD-028 attend **+02:00** « comme PHP », et la copie de `LegacyClock` garde +02:00. attachment-service suit l'oracle pour la représentation (SC-ATTACH-029). Recommandation de Paul : vérifier SC-BOARD-028 contre le même oracle (board est peut-être concerné), puis aligner les deux services sur le comportement mesuré.

## 2026-12-09 : board T5 et attachment T1, décisions retenues (recommandations de Paul)

Décidées par l'utilisateur le 09/12/2026 (« retiens les recommandations de Paul ») ; options et motifs dans `phase-3-board-workorder-t5.md` et `phase-4-attachment-workorder-t1.md`.

| Décision | Retenu |
|---|---|
| D-T5-1 (commutation de la purge avec la route T5) | **b** : interrupteurs relus à chaque passe, commutés à chaud dans la même opération que la route, verrou MariaDB commun comme filet (aucune recréation d'`api` ni de `board` à la bascule ou au retour arrière) |
| D-T5-2 (erreurs de stockage rejouées par l'outbox) | **a** |
| D-T5-3 (port de stockage laissé sur Symfony en T5) | **a** |
| D-T5-4 (grand tableau purgé en une transaction) | **a** |
| D-T5-5 (clôture, retrait du code Symfony) | **a** : plus tard, hors phase 3 |
| D-ATT-4 (calendrier) | **a** : bascules après T5 de board et ses 48 h ; bloquant pour la répétition |
| D-ATT-6 (403 au lieu de 400 sur le fichier d'un autre) | **b** (T2) |
| D-ATT-7 (`/content` fichier S3 absent, identifiants non numériques) | **a** : 404 pour ces deux cas ; noms contenant `/` : correction du renommage en T2 |
| D-ATT-8 (message d'échec de conversion explicite) | **b** (T3) |
| D-ATT-10 (mesures M1–M12 avant la répétition de T1) | **a** ; chaque mesure exige l'accord explicite de l'utilisateur au moment de la lancer |
| D-ATT-11 (`/uploads` public) | **a** |
| D-ATT-12 (fichiers orphelins) | **a** : conservés et mesurés. Annoté le 31/12/2026 : supprimer un commentaire libère désormais ses fichiers (E11 corrigé, SC-COMMENT-024) ; la purge de la corbeille libère aussi ceux des textes et garde ceux qui servent encore ailleurs (SC-TRASH-020, SC-TRASH-021) ; les orphelins d'avant restent conservés. Révisé le 31/12/2026, accord de l'utilisateur : ils se comptent puis se suppriment **à la main**, sans tâche planifiée ([fichiers-orphelins.md](../ops/fichiers-orphelins.md), SC-ATTACH-070, SC-TRASH-024, SC-TRASH-025) |
| D-T1-1 (latence de `/uploads`) | **b** : bloquant seulement si attachment-service dépasse Symfony de plus de 20 ms en p95 sur la même pile |
| Q-T0-1 (type MIME des bureautiques) | **b** : affiner par l'extension finale quand Tika rend un type générique |
| Q-T0-2 (heure ambiguë d'octobre) | **a**, après mesure de SC-BOARD-028 contre le même oracle (confiée à BackAli dans l'ordre T5) |
| Q3 (droits de la clé de stockage) | clé distincte limitée au préfixe, avec `s3:ListBucket` ; **à créer par l'utilisateur** |

Restent ouvertes : Q1 (pilote `s3` ou `local` en exploitation), Q2 (`AWS_S3_PUBLIC_URL` renseignée ou non), à confirmer avant la répétition de T1 ; les valeurs de D-T4-1 à 6 et D-F-T4-1.

## 2026-12-10 : bascules T2, T3 et T4 de board, surveillance et annonce (D-T2T4-SURV)

Décidée par l'utilisateur le 10/12/2026 ; appliquée dans [runbook-bascule-board-T2-T4.md](../ops/runbook-bascule-board-T2-T4.md).

| Décision | Retenu |
|---|---|
| D-T2T4-SURV-1 (surveillance après chaque bascule de T2, T3, T4) | `verify=check` à **T+1 h et T+4 h** (au lieu de T+1 h, T+24 h, T+48 h). Le contrôle à chaud de T0+1 min fait partie de la bascule et reste. Seuils et règle d'arrêt inchangés (V1 ou V2 > 0 : arrêt et remontée) |
| D-T2T4-SURV-2 (annonce) | **Aucune annonce T-24 h** pour T2, T3 et T4 : l'application n'a pas d'utilisateurs (Q6 / D4 tranchée pour ces tranches ; G-T2-1, G-T3-1, G-T4-1 sans objet) |
| D-T2T4-SURV-3 (enchaînement) | La tranche suivante peut partir **dès que les contrôles de T+1 h et T+4 h sont conformes** ; les portes « 48 h stables » (P3-T3, P3-T4) se lisent ainsi |
| Inchangé | **Go explicite de l'utilisateur au moment de lancer chaque bascule** ; règle LIFO ; seuil de commutation figé (0 × 5xx, ≤ 5 sondes sans réponse par route) ; P8 (répétition RB0–RB9 de T2 réussie) |

Reste ouverte (Paul) : **Q-SURV-PC** — la phase commune (recréation de `board` sous T1) garde sa porte « T+24 h vert avant T2 » ; recommandation de Paul : l'aligner sur T+1 h et T+4 h, à confirmer par l'utilisateur. **Close le 11/12/2026 : voir D-SURV-PC ci-dessous.**

## 2026-12-11 : critère de la répétition de T2 (D-U9-a-2) et porte de la phase commune (D-SURV-PC)

Décision de l'utilisateur du 11/12/2026 (D-U9-a-2), à la suite de la [répétition du 11/12](../reviews/2026-12-11-board-t2-rehearsal-rb2-replay.md) §6. Appliquée dans le [workorder T2](phase-3-board-workorder-t2.md) §9 et le [runbook](../ops/runbook-bascule-board-T2-T4.md) §4.

| Décision | Retenu |
|---|---|
| D-U9-a-2 (critère de RB2, RB4 et RB7 de la répétition de T2) | **Option 1.** Charge inchangée (workorder T2 §9 : 4 écrivains à 2 op/s, 8 op/s, 2 listes neuves par phase, 20 s avant et 20 s après la commande). RB2, RB4 et RB7 sont jugés sur **ce qui est servi par board-service seul** : 0 × 5xx servi par board, aucun écart de position né pendant un segment servi par board, coupure au seuil figé. Les **500 et doublons de position servis par Symfony** (sans verrou, défaut antérieur à T2 et extérieur à elle, R-SYM) sont **consignés à part, sans arrêt** ; ils ne rendent plus une phase « non probante ». Règle opératoire : workorder T2 §9, « Critère D-U9-a-2 » |
| D-U9-a-2, inchangé | Seuil de coupure figé (0 × 5xx, ≤ 5 sondes sans réponse par route) ; V3, V4, V5, V7 = 0 ; outbox sans `FAILED` ; tout 5xx ou écart de position imputable à board-service, ou non attribuable, **arrête** la répétition ; pas de relance pour obtenir un passage favorable ; U9 (**a**, sans gel des écritures) reste la règle de la bascule réelle |
| D-SURV-PC (porte de la phase commune, ex-Q-SURV-PC) | **Recommandation de Paul appliquée** : la PC est surveillée comme les tranches, `check-t2.sh pc` à T0+15 min, **T+1 h et T+4 h** (au lieu de T+1 h et T+24 h) ; T2 peut partir dès que ces contrôles de la PC sont conformes (go explicite toujours dû). **Statut : présentée à l'utilisateur le 11/12/2026, passée sans objection, pas confirmée expressément** ; elle redevient T+24 h sur simple demande de l'utilisateur. Raison : aucun utilisateur ; la PC ne change que l'image de `board` sous T1, avec `api:80` comme port d'abri |

Reste ouverte (Paul) : **Q-SURV-PC** — la phase commune (recréation de `board` sous T1) garde sa porte « T+24 h vert avant T2 » ; recommandation de Paul : l'aligner sur T+1 h et T+4 h, à confirmer par l'utilisateur.

## 2026-12-14 : droit `INSERT` de board sur `taskora.attachment` pour T4 (G-T4-SQL)

Décision de l'utilisateur du 14/12/2026, à la suite de la [répétition U9a2 du 11/12](../reviews/2026-12-11-board-t2-t4-rehearsal-u9a2.md) §4.1 et §7 (le rejeu de `db-init`, variante A, a fait servir 3 × 500 par board sur T1 et T2 pendant sa fenêtre sans droits). Appliquée dans le [runbook](../ops/runbook-bascule-board-T2-T4.md) §6.3 et le [workorder T4](phase-3-board-workorder-t4.md) §8.

| Décision | Retenu |
|---|---|
| G-T4-SQL (ex-N-SQL) | **Variante B.** Le droit est accordé par une seule instruction additive, `GRANT INSERT ON taskora.attachment TO 'board'@'%'` suivie de `FLUSH PRIVILEGES`, exécutée avec le compte root dans le conteneur `database`. **Aucun `REVOKE`**, aucun rejeu de `db-init` pour T4 |
| Conséquences | P5-T4 se lit « droit `INSERT` accordé par la variante B, puis `set BOARD_T4_UPSTREAM=board:8080` » ; G-T4-5 autorise ce `GRANT`. Critères inchangés : seule différence de droits `+ taskora.attachment INSERT` pour `board` (aucune autre ligne dans `TABLE_`, `COLUMN_`, `SCHEMA_`, `USER_PRIVILEGES` de `board` et `identity`), 0 × 5xx aux sondes T1, T2 et `/api/me` pendant le `GRANT`. Le piège du rejeu ultérieur de `db-init` sans `-e BOARD_GRANT_COMMENT_FILES=on` reste (il retirerait le droit) : G-T4-ENV inchangé. D-T4-4 inchangée (droit conservé au retour arrière) |
| Exercice exigé avant P4-T4 | Une fois, sur une pile neuve `-p taskora-rehearsal`, sondes T1, T2 et `/api/me` actives pendant le `GRANT`, puis RB0–RB9 de T4 rejoués avec la variante B à la place du rejeu (workorder T4 §8, RB2 et RB7 : « droit appliqué, puis `set` ») |

## 2026-12-11 : notification-service (phase 5), décisions (D-NOTIF-1 à 7 tranchées le 14/12 ; 8 à 10 ouvertes)

Cadrage : [phase-5-notification-cadrage.md](phase-5-notification-cadrage.md) (faits NF1–NF26, écarts EN1–EN8) ; ordre de travail : [phase-5-notification-workorder-t0.md](phase-5-notification-workorder-t0.md). Recommandation de Paul indiquée pour chacune. Avis de BackAli et de Manuel à recueillir à l'étape 0 de T0 ; ils peuvent amender les options avant décision.

| Réf. | Question | Options | Recommandation de Paul | Bloque |
|---|---|---|---|---|
| D-NOTIF-1 | Données pendant la cohabitation | a. `taskora.notification` et `taskora.push_subscription` partagées en place + schéma technique `notification` (comme U6-A, D-ATT-1) ; b. copie dans le schéma `notification` avec synchronisation | **a** : aucune reprise, retour arrière sans copie, Symfony reste écrivain pendant les retours arrière de board | T0 |
| D-NOTIF-2 | Source des notifications | a. garder le message `NotificationRequested/v1` composé par board-service et livré par HTTP à `/internal/notifications` (contrat figé) ; RabbitMQ et consommation des événements de domaine plus tard ; b. passer maintenant à RabbitMQ : notification-service consomme `MemberAdded`, `CommentPosted`… et compose lui-même les textes | **a** : aucun nouveau composant d'infrastructure, textes déjà prouvés à la parité PHP dans board (`NotificationTexts`), précédent U7-a | T0 |
| D-NOTIF-3 | Idempotence de `/internal/notifications` entre Symfony et notification-service | a. reçu **partagé** `taskora.internal_event_receipt` (droits `SELECT, INSERT`), écrit dans la même transaction que les notifications ; b. reçu propre dans `notification` + lecture de celui de Symfony ; c. reçu propre seulement | **a** : seule option sans doublon possible lors d'un rejeu après commutation (SC-NOTIF-027) ; b demande deux lectures et laisse une fenêtre dans le sens inverse ; c crée des doublons au retour arrière | T0 |
| D-NOTIF-4 | Adresse de `/internal/notifications` et secret (T3) | a. adresse fixe `web:8088` (U14) par une nouvelle variable de board `NOTIFICATION_INTERNAL_URL`, **une** recréation de `board` (regroupée avec celle de `STORAGE_INTERNAL_URL`, D-ATT-5), nouveau secret `INTERNAL_SECRET_BOARD_TO_NOTIFICATION` accepté aussi par Symfony sur `/internal/notifications` seulement pendant la transition (un déploiement d'`api`, regroupé avec celui d'attachment) ; b. idem avec le secret existant `INTERNAL_SECRET_BOARD_TO_SYMFONY` connu des deux destinataires (précédent U14, aucun changement de Symfony) ; c. pas de reprise : Symfony crée les notifications jusqu'à la fin de la cohabitation (et garde la clé VAPID privée) | **a** : avec b, notification-service détiendrait un secret qui ouvre aussi les endpoints de stockage de Symfony (`/internal/storage/release` supprime des fichiers) ; a respecte U12 et suit D-ATT-5 = b | T0 (noms des variables), T3 (déploiement) |
| D-NOTIF-5 | Envoi Web Push après la réponse | a. file **persistante** `notification.push_delivery` écrite dans la transaction de la notification, envoi immédiat après validation puis relais toutes les 5 s ; 5xx, 429 et erreurs réseau rejoués 3 fois (1 min, 5 min, 15 min), jamais au-delà de 24 h (TTL) ; un doublon de bannière éventuel porte le même `tag` et remplace la précédente ; b. parité stricte : file en mémoire après validation, perdue si le processus s'arrête, aucun nouvel essai | **a** : rien n'est perdu à un redémarrage ou à un retour arrière de T3 ; le seul effet visible possible (bannière en double) est absorbé par le navigateur | T0 (schéma) |
| D-NOTIF-6 | Bibliothèque Web Push | a. implémentation interne RFC 8291 (aes128gcm) et RFC 8292 (VAPID, JWT ES256) sur la JCA du JDK, prouvée par les vecteurs de la RFC, un déchiffreur indépendant et l'oracle `minishlink/web-push` v11 ; b. bibliothèque tierce Java (version, maintenance et CVE à vérifier par BackAli sur Maven Central ; les candidates connues dépendent de BouncyCastle) | **a** : environ 300 lignes, aucune dépendance cryptographique supplémentaire, comportement entièrement testé ; b seulement si BackAli trouve une bibliothèque maintenue sans dépendance lourde | T0 |
| D-NOTIF-7 | Écarts EN1 à EN7 (à confirmer par le miroir) : EN1 notification sans carte → **500** au marquage et à la suppression (bogue actuel) ; EN2 notification d'un autre → 404 `Erreur` (fuite) ; EN3 carte dans la corbeille → 404 même pour le destinataire ; EN4 id non numérique ; EN5 valeurs JSON non chaînes (500 possible) ; EN6 `\n` final accepté dans les clés ; EN7 abonnement concurrent → 500. Corps non objet → 400 `JSON invalide.` (U13) | a. tout corriger dans notification-service (divergences voulues listées dans les tests miroir) ; b. parité stricte ; c. au cas par cas. **Sous-question** : corriger aussi EN1 (et EN2) dans Symfony, dans le déploiement d'`api` déjà requis par D-NOTIF-4 = a (et D-ATT-5 = b) | **a** ; sous-question : **oui** pour EN1 et EN2 (correctif de quelques lignes avec test PHPUnit ; sans lui, chaque retour arrière de T1 réintroduit le bogue). Si EN1 est confirmé avant ce déploiement, Paul le signale comme incident : les notifications `board_invite`, `member_joined`, `member_removed` ne peuvent être ni marquées lues ni supprimées une à une | T1 |
| D-NOTIF-8 | Rythme des bascules | Rythme indiqué comme retenu par l'utilisateur dans la commande du cadrage (11/12/2026), sur le modèle de D-T2T4-SURV : contrôle à chaud à T0+1 min, `verify=check` à **T+1 h et T+4 h**, **aucune annonce**, tranche suivante dès que T+1 h et T+4 h sont conformes ; inchangés : go explicite à chaque bascule, règle LIFO, seuil 0 × 5xx et ≤ 5 sondes sans réponse | **confirmé le 15/12/2026** par l'utilisateur | T1 |
| D-NOTIF-9 | Calendrier | a. développement de T0 dès les décisions ; bascules après T5 de board basculée et conforme, **intercalées** avec celles d'attachment, une seule tranche tous services confondus dans sa fenêtre T0 → T+4 h ; b. bascules seulement après T4 d'attachment (strictement séquentiel) ; c. en parallèle d'attachment sans règle | **a** : le rythme court rend l'intercalage peu coûteux ; T1 de notification (lecture et marquage) corrige au plus tôt EN1 | T1 |
| D-NOTIF-10 | Mesures N1–N7 sur la base de travail | a. exécutées par Manuel, avec l'accord explicite de l'utilisateur au moment de les lancer, session en lecture seule, nombres seulement, avant la répétition de T1 (comme U11, D-ATT-10) ; b. autre calendrier | **a** | T1 |

Questions à l'utilisateur (valeurs non secrètes, cadrage §10.1) : **Q-N1** VAPID configuré en exploitation (oui/non) ; **Q-N2** fourniture par l'utilisateur de `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY`, `VAPID_SUBJECT` à notification-service, sous les mêmes noms, avant P3-T2 (aucun agent ne lit `backend/.env`) ; **Q-N3** `VAPID_SUBJECT` renseigné (oui/non).

### 14/12/2026 : décision de l'utilisateur

L'utilisateur suit les recommandations de Paul : **D-NOTIF-1 à 6 = a** ; **D-NOTIF-7 = a** (corriger EN1 à EN7 dans notification-service) et **oui** pour corriger aussi EN1 et EN2 dans Symfony lors du déploiement d'`api`. **D-NOTIF-8, 9 et 10 restent ouvertes.** Aucun accord de bascule ni de mesure sur la base réelle n'en découle.


### 15/12/2026 : décision de l'utilisateur

L'utilisateur suit les recommandations de Paul (« Oui, je les suis », dans le chat) : **D-NOTIF-8 = rythme confirmé** (contrôle à chaud à T0+1 min, `verify=check` à T+1 h et T+4 h, aucune annonce, tranche suivante dès que T+1 h et T+4 h sont conformes ; go explicite à chaque bascule, règle LIFO, seuil 0 × 5xx et ≤ 5 sondes sans réponse) ; **D-NOTIF-9 = a** (bascules après T5 de board, intercalées avec celles d'attachment, une seule tranche tous services confondus dans sa fenêtre de T0 à T+4 h) ; **D-NOTIF-10 = a** (mesures N1–N7 par Manuel, session en lecture seule, nombres seulement, avant la répétition de T1). **Les D-NOTIF-1 à 10 sont toutes décidées.** Restent ouvertes Q-N1 à Q-N3 (pour T2) et le format des clés VAPID.

Ces décisions n'accordent **aucun go de bascule** ni **aucune mesure sur la base réelle** : chacun demande l'accord explicite de l'utilisateur au moment du lancement.

## 2026-12-15 : enveloppe HTTP des erreurs d'identity et de board (D-TK1-1, TK-1)

Contexte : ticket TK-1 de [backend.md](../ci/requests/backend.md), PR #47. Le 401 est corrigé (`Content-Type` sans charset, `Cache-Control: no-cache, private`). Les écarts ci-dessous restent.

| Réf. | Divergence | Décision |
|---|---|---|
| D-TK1-1 | **405** d'une route connue : `Allow` présent chez Java et absent chez Symfony ; corps français (`Méthode non autorisée.`) au lieu du message Symfony ; `Cache-Control` | **acceptée**, aucune correction (décidée le 15/12/2026 par l'utilisateur) |
| D-TK1-1 | **404 route inconnue** : corps (message Symfony `No route found…`) et `Cache-Control` | **acceptée**, aucune correction (décidée le 15/12/2026 par l'utilisateur) |
| D-TK1-1 | **400 avec message non ASCII** : corps (Jackson écrit les accents en clair, `JsonResponse` de Symfony les échappe en `é`) et `Cache-Control` | **acceptée**, aucune correction (décidée le 15/12/2026 par l'utilisateur) |
| D-TK1-1 | **401 « Unable to find key "username" … »** : guillemet du message écrit `\"` par Jackson, `"` par Symfony | **acceptée**, aucune correction (décidée le 15/12/2026 par l'utilisateur) |

Non couvert par cette décision : le `Cache-Control` du 404 d'un tableau inexistant côté board (constaté par lecture du code, non joué). Il reste dans `PENDING_DECISION` de `ErrorEnvelopeMirrorCompatibilityTest` (board) jusqu'à décision.

## 2026-12-15 : board, `LegacyClock` et heure ambiguë d'octobre (D-BOARD-OCT-1)

Contexte : NF17 (notification T0) et Q-T0-2 = a (09/12/2026). [Mesure du 15/12/2026](../reviews/2026-12-15-board-heure-ambigue-octobre.md) : l'écart est confirmé, PHP lit `2026-10-25 02:30:00` en `+01:00` et `purgeAt` résout la date lue avant d'ajouter 30 jours. Correctif et test miroir nouveau dans la PR `fix/board-legacyclock-heure-ambigue-octobre` (brouillon). Ordre de travail : [phase-3-board-workorder-octobre.md](phase-3-board-workorder-octobre.md).

| Réf. | Question | Options | Recommandation | Bloque |
|---|---|---|---|---|
| D-BOARD-OCT-1 | Modifier les tests existants qui figent l'ancien comportement (`LegacyClockTest#ambiguousOctoberHour`, `TrashDisplayOracleTest` : `KNOWN_GAP_Q_T0_2` et `KNOWN_GAP_Q_T0_3`, `GetBoardIT#invitationsVisibleToMember`, `DateCompatibilityIT` l. 73, commentaire de `board-reference.sql`) | a. oui, aligner leurs attendus sur PHP dans la PR (un commit `test(board)` séparé) ; b. non : garder board tel quel et accepter l'écart d'une heure (divergence documentée) | **a** : l'oracle PHP réel donne raison au correctif ; effet sur les données existantes nul (F13 = 0) | CI verte de la PR |

**Décision de l'utilisateur, 15/12/2026 : D-BOARD-OCT-1 = a.** Question posée dans le chat : « Autorisez-vous la modification de ces tests existants de board pour les aligner sur PHP (option a de D-BOARD-OCT-1) ? » ; réponse écrite de l'utilisateur : « Oui, option a » (confirmée une seconde fois directement dans la session de la PR après un premier relais). Périmètre exact : `LegacyClockTest#ambiguousOctoberHour`, `TrashDisplayOracleTest` (`KNOWN_GAP_Q_T0_2` et `KNOWN_GAP_Q_T0_3`), `GetBoardIT#invitationsVisibleToMember`, `DateCompatibilityIT`, commentaire de `board-reference.sql` ; rien d'autre. Aucun déploiement n'en découle.

## 2026-12-15 : attachment, copie de `LegacyClock` et heure ambiguë d'octobre (D-ATTACH-OCT-1)

Contexte : la copie de `LegacyClock` d'attachment-service (A-ATT-5) portait le même défaut que board avant la PR #50 : `2026-10-25 02:30:00` lu en `+02:00` au lieu de `+01:00` (PHP), et `purgeAt` d'une heure inexistante de mars calculé sans résoudre la date lue d'abord (`2026-03-29 02:30:00` → `2026-04-28T02:30:00+02:00` au lieu de `03:30:00+02:00`). Mesure de référence : [2026-12-15-board-heure-ambigue-octobre.md](../reviews/2026-12-15-board-heure-ambigue-octobre.md) (même image `api`, même `php.ini`). Ordre de travail : [phase-4-attachment-workorder-octobre.md](phase-4-attachment-workorder-octobre.md).

| Réf. | Question | Décision | Justification |
|---|---|---|---|
| D-ATTACH-OCT-1 | Aligner la copie d'attachment sur PHP comme board (D-BOARD-OCT-1 = a) ? | **Oui** (demande de l'utilisateur du 15/12/2026) : heure ambiguë d'octobre → décalage le plus tardif (`+01:00`) ; `purgeAt` = date lue résolue, puis +30 jours calendaires en gardant son décalage quand il reste valide. Copie de nouveau identique à board (A-ATT-5), hors `now()`/`CommentClockPort` (board) et `month()` (attachment). | Oracle PHP réel ; la présentation ATOM (`AttachmentView`) suivait déjà PHP. Effet sur la production nul : seuls `nowWall`, `toWall` et `month` servent au code de production d'attachment ; à corriger avant la bascule d'attachment. |

Tests : `LegacyClockPhpParityTest` **nouveau** (25 cas, 7 rouges avant correctif). **Aucun test existant modifié** : `LegacyClockTest` d'attachment ne reprenait pas l'heure ambiguë (écart déjà noté dans son commentaire) et ses `purgeAt` hors changement d'heure restent valables. Aucun déploiement n'en découle. Hors périmètre : la copie de notification-service (N-ADR-8) porte encore le défaut.


## 2026-12-15 : notification, copie de `LegacyClock` et heure ambiguë d'octobre (D-NOTIF-OCT-1)

Contexte : la copie de `LegacyClock` de notification-service (N-ADR-8) portait le même défaut qu'attachment avant la PR #52 : `2026-10-25 02:30:00` lu en `+02:00` au lieu de `+01:00` (PHP), et `purgeAt` d'une heure inexistante de mars calculé sans résoudre la date lue d'abord (`2026-03-29 02:30:00` → `2026-04-28T02:30:00+02:00` au lieu de `03:30:00+02:00`). Le job `notification-quality` signalait l'écart avec attachment. Mesure de référence : [2026-12-15-board-heure-ambigue-octobre.md](../reviews/2026-12-15-board-heure-ambigue-octobre.md). Ordre de travail : [phase-5-notification-workorder-octobre.md](phase-5-notification-workorder-octobre.md).

| Réf. | Question | Décision | Justification |
|---|---|---|---|
| D-NOTIF-OCT-1 | Aligner la copie de notification sur PHP comme board (D-BOARD-OCT-1 = a) et attachment (D-ATTACH-OCT-1) ? | **Oui** (demande de l'utilisateur du 15/12/2026) : heure ambiguë d'octobre → décalage le plus tardif (`+01:00`) ; `purgeAt` = date lue résolue, puis +30 jours calendaires en gardant son décalage quand il reste valide. Copie de nouveau identique à attachment (commit `41e7d04`, PR #52), hors `package` et éléments du port (`implements LegacyClockPort`, import, `@Override`). | Oracle PHP réel. Effet sur la production nul : `LegacyClock` est un bean (`PersistenceConfig#legacyClock`) qu'aucune classe de production n'injecte, ni directement ni par `LegacyClockPort` ; la présentation ATOM (`NotificationView`) suivait déjà PHP (N-ADR-8 point 2). |

Tests : `LegacyClockPhpParityTest` **nouveau** (25 cas, 7 rouges avant correctif). **Aucun test existant modifié** : `LegacyClockTest` de notification ne teste pas l'heure ambiguë, et ses `purgeAt` hors changement d'heure restent valables. CI : la normalisation des jobs `notification-quality` et `attachment-quality` retire désormais tout l'en-tête d'origine (avant `package`), et non plus seulement sa première ligne ; celle de notification retire aussi les éléments du port. Aucun déploiement n'en découle.

### 15/12/2026 : compléments de l'utilisateur (TK-1 et VAPID)

- **D-TK1-2** : le `Cache-Control` du 404 d'un tableau inexistant côté board, qui diffère de Symfony, est **accepté comme divergence** (même traitement que D-TK1-1). Statut et corps sont identiques.
- **VAPID** : l'utilisateur indique que ses clés viennent de `app:push:keys` (base64url sans remplissage) : le format est compatible avec notification-service, aucune conversion.
- **Heure ambiguë d'octobre (board)** : l'utilisateur demande un ordre de travail board (mesure sur pile jetable, puis correctif proposé). Aucun test existant ne sera modifié sans son accord écrit.

## 2026-12-16 : modifications de tests autorisées par l'utilisateur (D-TESTS-1612)

L'utilisateur autorise Paul, le 16/12/2026, à modifier les tests existants faux ou périmés (PR #54, #60, #65, #66 et suite), sur sa décision, chaque cas étant consigné ici. Règles maintenues : modifications faites par les Testeurs (jamais par les Codeurs), même intention vérifiée, aucune garde affaiblie.

### PR #65 (attachment-compat T2), commits 19c3fb3 et 996210e — décision de Paul
| Test | Avant | Après | Motif |
|---|---|---|---|
| `T2MirrorCompatibilityTest#sameRename` | `@MethodSource` en `Stream<String[]>` | `Stream<Arguments>`, paramètres `(label, body)` ; 12 cas, valeurs et assertions identiques | test faux par construction : JUnit dépliait le tableau (erreur de conversion) |
| `T2MirrorCompatibilityTest#sameRefusal` + `T1MirrorSeed#assertSame` | comparaison brute du corps | pour les 4 cas « 044 405 … liste » seulement, normalisation bornée `cards/<id de la jumelle de ce côté>/attachments` → `cards/{card}/attachments` ; statut, en-têtes et reste du corps à l'identique ; 22 cas | les cartes jumelles ont par nature des id différents |
| `T2MirrorCompatibilityTest#sameListing` | cartes partagées de `PAIR` | deux cartes jumelles dédiées ; mêmes envois et assertions | dépendance à l'ordre (`renameSeparatorsDv15` écrit sur la seule jumelle attachment) |

Ajout (pas une modification) : `LocalObjectStoragePermissionsTest` (3 cas, écrits avant le code).

### D-ATTACH-T2-PERM : mode des fichiers locaux d'attachment-service (BackAli, validé par Paul)
Le produit s'aligne sur Symfony : `LocalObjectStorage#put` n'impose plus `0644`. Les fichiers sont créés en 0666, filtrés par l'umask ou par l'ACL par défaut du dossier, en `NOFOLLOW_LINKS`. Raison : un chmod réécrit le masque d'ACL et empêche le retour arrière vers Symfony de réécrire ou de supprimer les fichiers. SC-ATTACH-051 reste satisfait sans ACL sous umask 022. Spec mise à jour : `phase-4-attachment-workorder-t2.md`. Réserves non bloquantes du Reviewer : l'écrasement n'est pas atomique et conserve le mode, comme PHP.

### PR #54 (Symfony EN1/EN2), commit d673f18 — décision de Paul
- Oracle PHP T0 de notification (`services/notification-service/src/test/resources/php-oracle/t0-*.json`) régénéré par `generate.sh` sur une image construite depuis les sources corrigées. Cause : la garde de dérive refusait le `NotificationController.php` modifié volontairement par 5c0f887.
- Changements : en-tête (`header.image`, sha256 de `NotificationController.php`) des 6 fichiers ; corps de `t0-endpoint`, `t0-subscription`, `t0-payload`, `t0-presenter` et `t0-hash` identiques octet pour octet ; dans `t0-webpush` (O6), seul le matériel aléatoire régénéré à chaque passage (clés synthétiques, sels, `exp`) change. Les attendus déterministes et les 608 valeurs scalaires sont inchangés.
- L'oracle ne contient aucun attendu EN1/EN2 : ceux-ci sont couverts par le nouveau `backend/tests/Controller/NotificationEn1En2Test.php` (SC-NOTIF-022). Aucun test Java ou PHP existant n'est modifié.
- Suite CI pour Manuel (non bloquant) : ajouter `-o Acquire::Retries=3` à l'`apt-get update` du Dockerfile de board (deux échecs dus à des miroirs Ubuntu désynchronisés).

## 2026-12-16 : portes de la bascule de board (Paul, sur avis de Manuel)
- **D-SURV-PC, dérogation refusée** : GO-PC se déroule après Q7 vert (le démon a démarré le 16/12 à 10:25:13Z, donc Q7 est vert le 17/12 à 10:25Z), selon la règle normale. La dérogation n'économiserait que quelques heures, et la cause des redémarrages de la machine n'est pas traitée.
- **P4-T5, répétition obligatoire** : avant GO-T5-1, la répétition RB0–RB9 de T5 est faite sur une pile jetable (bascule, retour arrière, exactement un exécutant de purge par passe, SC-TRASH-012), avec compte rendu dans `docs/reviews/`. Elle peut avoir lieu pendant la surveillance de T2 à T4.
- **Scripts de recette (PR #70)** : leur première exécution doit se faire sur une pile jetable, pas en production.

### PR #60 et #66 (notification T1) — décision de Paul
Chemins sous `services/notification-service/src/test/java/com/taskora/notification/`. Modifications faites par BackTesteur.
| Test | Avant | Après | Motif |
|---|---|---|---|
| `security/NotificationAuthIT#methodsNotServed`, cas 4 (#60) | `Allow: GET` attendu pour `POST /api/notifications/unread-count` | `Allow: GET, DELETE` ; égalité exacte conservée | test faux : la route Symfony `DELETE /api/notifications/{id}` n'a pas de requirement et capte `unread-count` ; Symfony cumule les méthodes et répond `GET, DELETE`, comme le service |
| `adapter/in/web/NotificationMarkingIT#maximumIdentifier` (#60) | insertion de l'id `Integer.MAX_VALUE` sans nettoyage | mêmes corps et assertions ; `finally` : suppression de la ligne et `AUTO_INCREMENT = 1` | pollution du conteneur partagé : `NotificationDbPrivilegesIT.allowedWrites` (non modifié) échouait selon l'ordre d'exécution (« Out of range ») |
| `support/SqlInstrumentation` l. 77 et 80 (#60) | `name.equals("…")` | `"…".equals(name)` | OpenRewrite EqualsAvoidsNull ; aucune différence de comportement |
| `compat/T1MirrorSeed#idOf` (#66) | `Integer.valueOf` sans garde | 0 en cas de `NumberFormatException` | les cas 19 et 20 (2147483648, 99999999999) plantaient avant toute assertion ; leurs contrôles n'utilisent pas l'id |
| `compat/T1MirrorSeed` `NDV10_ID` (#66) | côté Symfony : `SF_ROUTE_PARAMETER` seul | `SF_ROUTE_PARAMETER` ou `NOT_FOUND` | attendu faux : PHP 64 bits convertit ces id et Symfony répond 404 « Ressource introuvable. ». La règle du miroir (réponse de main ou réponse corrigée) s'applique, comme pour EN4_ROUTE. L'attente sur le service est inchangée |

### PR #71 (notification T2) — décisions de Paul
- Commit de référence des tests de T2 : `25e9825`. Code : `6372a42`. `git diff 25e9825..6372a42 -- services/notification-service/src/test` est vide.
- `compat/T2MirrorSeed#subscribeBySymfony` (fichier du WIP 4598a54) : `json(r).get("id").asInt()` devient « `path("id")` entier > 0, sinon échec explicite ». C'est un renforcement (semis borné, §3.2 de l'ordre de travail).
- **D-NOTIF-T2-3** : voir la section « notification T2, test de T1 périmé (D-NOTIF-T2-3) » ci-dessous (commit `cd2bb17`, #71 seulement).
- **D-NOTIF-T2-5** : les passes compat T2 (NT1-T2) sont une condition de bascule de T2, pas de fusion.
- Mineurs du Reviewer acceptés et différés : `SendTestPushService:55` (vérifier VAPID par le port), `JdbcUnitOfWork:36` (rejeu sans pause sur 1213/1020), `PushController#decode` (corps > 1 Mio → 400, absent du contrat : à spécifier).
- **P4-T5 levée (17/12/2026)** : la répétition de T5 sur la pile jetable `taskora-rep-t5` est conforme (`docs/reviews/2026-12-17-repetition-t5.md`, PR #70). Recréation d'`api` : 502 sur 1 requête par route Symfony (< 0,2 s) ; une seule passe `executed`, côté board ; le retour arrière est conforme, avec `verify_check t5` à 0. Limites : pile quasi vide (le 502 peut être plus long en production), sans notification, sans surveillance de 4 h. GO-T5-1 reste conditionné à T4 conforme à T+4 h.
- **Scripts de recette (PR #70)** : validés sur la pile jetable, avec une correction de l'idempotence. Compte de recette de production : `hr@ubix-software.com` (trousseau `taskora-recette`, connexion vérifiée le 16/12, champ `token` confirmé).

## 2026-12-17 : import-service (phase 6) et gateway (phase 7), décisions de Paul

Délégation de l'utilisateur (« tranche et consigne », 16 et 17/12/2026).

### Import (phase-6-import-cadrage.md §13)
- **D-IMP-1 à D-IMP-9 retenues telles que proposées** : table `trello_import_file` partagée et schéma `import` (1) ; écritures du tableau par board-service via `POST /internal/imports/trello` (2) ; pas de RabbitMQ, appels internes par `web:8088` avec un secret par appelant (3) ; fichiers copiés par attachment-service (4) ; tranches T0, T1 et T2, T1 après T5 de board, T2 après T2 et T4 d'attachment (5) ; EI1–EI7 corrigés, EI8–EI10 conservés, redirections limitées à la liste blanche (6) ; reprise de la commande en ligne (7) ; SC-IMPORT-015 : non-membre → 404 (8) ; mesures I1–I6 en lecture seule (9). La porte P0-T0 est levée.
- **Q-I1** (compte Trello de recette) : `HYPOTHÈSE:` aucun compte n'est disponible. Le contrôle à chaud de T2 se fait donc sur le Trello simulé, et le premier transfert réel sera surveillé. Aucun agent ne crée ni ne lit d'identifiants Trello. À revoir si l'utilisateur en fournit un.
- **Q-I2** (usage du transfert) : la fonctionnalité est conservée à l'identique. Son retrait serait une décision métier, que Paul ne prend pas. La mesure I1 renseignera l'usage.

### Gateway (phase-7-gateway-cadrage.md §11, §13)
- **DP-GW-1 à DP-GW-7 retenues telles que proposées.**
- **Q-GW-1** : seuils E9 = 10 échecs par 15 min, par IP et par e-mail (valeur proposée), avec un interrupteur séparé pour couper la limite sans redéploiement.
- **Q-GW-2** : principe accepté pour F3 (retrait de `backend/` après une étiquette d'archive, image `api` conservée 30 jours). Ce point est lointain : il sera rappelé à l'utilisateur avant F3, car le retrait du code touche tout le dépôt.

### PR #70 (scripts de recette), commit 6be9d9b — D-TESTS-1612, décision de Paul
- `services/board-service/src/test/java/com/taskora/board/config/NginxClaimListenerStaticTest#noSecretAnywhere` est périmé depuis #58 (format `public_timed`, M12). L'interdiction globale de `$http_` dans un `log_format` devient une liste blanche stricte : seules `$http_referer` et `$http_user_agent` sont admises, et toute autre variable `$http_*` fait échouer le test en la nommant. Les autres assertions sont inchangées. Ajout du cas négatif `httpVariablesWhitelist` (`$http_authorization` et `$HTTP_COOKIE` refusées). Modification faite par BackTesteur. L'intention, aucun en-tête sensible dans les journaux, est conservée.

## 2026-12-16 : notification T2, test de T1 périmé (D-NOTIF-T2-3)

| Réf. | Question | Décision | Justification |
|---|---|---|---|
| D-NOTIF-T2-3 | `NotificationAuthIT#pushAndInternalAreNotServed` attend 404 sur les 5 routes push, servies depuis T2 : le modifier ? | **Oui** (Paul, sur délégation écrite de l'utilisateur, 16/12/2026) : les 5 arguments push sont retirés ; `POST /internal/notifications` et `GET /api/notificationsX` restent à 404. Source renommée `notServedInT1` → `notServedByNotification`, `@DisplayName` mis à jour ; méthode inchangée. | Test faux par construction en T2 (workorder T2 §8). Le 401 des 5 routes reste exigé par `PushAuthIT` (sans jeton, Basic, Bearer vide, signature altérée, autre clé, expiré, compte supprimé) : aucun affaiblissement, aucun ajout nécessaire. Commit `cd2bb17`, branche `feat/notification-t2` (PR #71) uniquement. |

## 2026-12-17 : notification, Sonar sur le 301 de la barre finale et S5852 (D-TESTS-1612)

| Réf. | Question | Décision | Justification |
|---|---|---|---|
| D-TESTS-1612 | Modifier un test existant et ajouter un test pour les alertes Sonar de la PR #60 ? | **Oui.** (1) `T1MirrorSeed.normalizedType` (S5852) : avant `contentType.replaceAll("[ \t]*;[ \t]*", ";")`, après `contentType.replaceAll("[ \t]*+;[ \t]*+", ";")`. (2) Test **nouveau** `NotificationRedirectEscapingTest` (SC-NOTIF-001) : verrouille le corps du 301 (échappement `& < > " '`, octets écrits littéralement), `Location` brute, `Content-Type` `text/html; charset=utf-8`, `Content-Length`, HEAD sans corps. | (1) Quantificateurs possessifs : la classe `[ \t]` ne contient pas `;`, donc aucun retour arrière n'est jamais utile ; mêmes correspondances (tabulations, espaces, plusieurs `;`), sémantique inchangée. (2) Non-régression avant remplacement de la méthode maison `escape()` par un assainisseur reconnu (alerte « Reflected XSS »). Le chemin ne porte que des barres finales : les caractères sensibles passent par la requête et l'en-tête `Host`. |

Complément D-TESTS-1612 (PR #71, porte SonarCloud rouge : S5852 persistant, S2699, couverture du nouveau code 79,8 % < 80 %) :

- `T1MirrorSeed.normalizedType` (l. 763) : avant `contentType.replaceAll("[ \t]*+;[ \t]*+", ";")`, après `HeaderNormalizer.compactSemicolons(contentType)`.
- `T2MirrorSeed.compared` (l. 696) : avant `type.replaceAll("[ \t]*;[ \t]*", ";")`, après `HeaderNormalizer.compactSemicolons(type)`.
  - `HeaderNormalizer` (test, package `compat`) est une boucle linéaire sans regex : supprime les espaces et tabulations adjacents à chaque `;`, rien d'autre. Équivalence avec l'ancienne regex vérifiée sur 16 entrées (`""`, `"a"`, `" a "`, `"a ; b"`, `"a\t;\tb"`, `"a;;b"`, `" ;"`, `"; "`, `" \t; \t;\t "`, `"text/html; charset=utf-8"`, etc.) et sur 200 000 chaînes aléatoires de l'alphabet `{espace, tab, ;, a, b}` : 0 divergence. La version possessive restait quadratique avec `replaceAll` sur une longue suite d'espaces sans `;`.
- `PushSubscribeIT#keyLowerBounds` et `#keyUpperBounds` (S2699) : avant `idOf(subscribe(BOB, subscription(fcm("bornes"), ...)));`, après `int id = idOf(subscribe(...)); assertThat(id).isPositive();`. Test renforcé, jamais affaibli (`idOf` vérifiait déjà le 201 et le schéma `IdOnly`).
- Test **nouveau** `VapidFingerprintCommandRunnerTest` (SC-NOTIF-025) : couvre en unitaire les 17 lignes du runner, jusqu'ici exercées seulement par un sous-processus (`VapidFingerprintCommandIT`) que JaCoCo ne mesure pas : mode demandé, configuré, non configuré, refus (code 1, message sur stderr), erreur technique (nom de classe seul, aucune valeur).

## 2026-12-22 : portes de board T3 et T4, tests d'import T0 et de gateway G0 (décisions de Paul, par délégation)

- **D-T3-1 à D-T3-5 = b, b, a, b, a** (ordre de travail T3 §10) : ce sont les valeurs par défaut du code déjà livré et répété.
- **D-T4-1 à D-T4-6 et D-F-T4-1 = a** (Q11, ordre de travail T4) : même motif.
- **G-T4-ENV** : `.env` n'est ni lu ni écrit par un agent. Tout rejeu de `db-init` passe donc `-e BOARD_GRANT_COMMENT_FILES=on`, tant que l'utilisateur n'a pas ajouté la clé.
- **D-TESTS-2212** : modifications de tests confiées à BackTesteur, dans des commits `test(...)` séparés, sans retrait d'assertion.

| Test | Modification | Motif |
|---|---|---|
| `frontend/docker/tests/taskora-upstream-migration.sh`, cas (a) | ajout de `IMPORT_T1_UPSTREAM=api:80 IMPORT_T2_UPSTREAM=api:80` à la fin de l'attendu | la liste fermée des clés s'allonge ; égalité exacte conservée |
| 5 tests d'import-service (`ImportRoutingCompatTest`, `TrelloImportParserFixtureTest`, `TrelloNameNormalizerOracleTest`, `CardNumberingTest`, `TrelloDateFromIdOracleTest`) | Spotless, et `"…".equals(x)` | mise en forme et OpenRewrite, sans effet sur le comportement |
| gateway `IdentityHeadersStrippedTest#identityHeadersNeverReachUpstream` | tableau passé comme un seul argument | JUnit dépliait le tableau : le corps du test n'était jamais exécuté |
| gateway `GatewayJwtFilterTest#validTokenReachesTheUpstream` | utilisateur distinct de celui de `schemeCaseIsIgnored` | WireMock (Jetty) réutilise l'en-tête mis en cache sur la connexion, sans tenir compte de la casse |
| gateway `LargeBodyStreamingTest`, `MemoryWatch` | pause entre deux `System.gc()` ; seuil de 32 Mio inchangé | la boucle sans pause affame la JVM |
| gateway, oracle `NginxRoutingOracle` | `upstream_import_tN` lu comme l'amont par défaut (après fusion d'import T0) | nouvelles variables nginx, valeur par défaut `api:80` |
| fichiers de test de `security-jwt` et `gateway` | Spotless | mise en forme |

## 2026-12-22 : import T0, gateway G0 et notification T3 (décisions de Paul, par délégation)

### Import T0 (revue du 22/12 et mesures du Dockerfile)
- **Mémoire** : `mem_limit` et `memswap_limit` à 1536 Mio, `MaxRAMPercentage=37`. À 768 Mio, le conteneur est tué (code 137) après cinq analyses d'un export de 20 Mio. I-ADR-6, compose, contrôle compose et Dockerfile changent ensemble. À remesurer en T1, avec HTTP.
- **Report à T2** : lecture et mise à jour de `trello_import_file`, et usage de `import.file_claim` (aucun scénario de T0 ne les couvre).
- **Report à T1, critères d'entrée** : filtre JWT, chargement de la clé, 401 et test de couverture ; borne de 64 Mio sur la commande produite et sur la multiplication des checklists de cartes de même `id` (M1 de la revue).
- **Écarts acceptés** : tri de `pos` en `BigDecimal` (à nommer dans I-ADR-7) ; date hors ISO 8601 → 400 (à préciser dans ID3).
- **Ouvert, à trancher avant T2** : redirection de Trello vers un stockage hors liste blanche (ID2), et `FILE_URL` contenant `..`.
- **D-TESTS-2212, extension** : Spotless sur les 23 autres fichiers de test d'import-service (f80fd35, mise en forme seule) ; `ImportRoutingCompatTest#checkMalformedAnsweredBySymfony` compare le champ `error` décodé, car Symfony échappe les accents en `\u00e9`.

### Gateway G0
- **G-ADR-5** : le chemin brut (`{`, `}`, `|`) et la requête brute sont relayés, mais la cible envoyée doit être celle qui a été jugée. Un contournement par `#` a été trouvé et corrigé avant toute fusion (293d874) ; des tests de non-régression sont ajoutés. `\` et `^` dans le chemin restent en 400 : écart accepté, plus sûr.

### Notification T3 (ordre de travail T3 §10)
- **T3-1 = oui** : les 6 tests listés au §6 peuvent être modifiés par BackTesteur, sans retrait d'assertion.
- **T3-2** : recréation de `board` regroupée avec attachment T4 si elle est prête, sinon T3 seule.
- **T3-3 = oui** (courts 502 acceptés, sans utilisateurs), **T3-4 = oui**, **T3-5 = oui** (abandon seulement si les bannières sont fautives), **T3-6 = oui** (21 min).
- **T3-7** : une hausse des échecs push n'impose pas le retour arrière, sauf 401/403 VAPID ou échecs répétés sur plusieurs hôtes.

### Compléments du 22/12 (après-midi)
- **Tomcat 11.0.29** retenu pour CVE-2026-118028. 11.0.30 est reportée : elle répond 414 au lieu de 400 à une ligne de requête trop longue (`TomcatQueryDivergenceIT`), à traiter dans une PR dédiée.
- **Notification T3, SC-NOTIF-038** : si le nouveau secret est égal à un secret d'identity, il est refusé avec un `ERROR`, et l'ancien secret de board reste accepté. Ancien vide et nouveau posé : seul le nouveau est accepté.
- **Notification T3, relais désactivé** : aucun envoi, y compris par le réveil après validation. `push-drain` reste possible sur commande.
- **Notification T3, purge** : les 7 jours se comptent depuis l'état final (dernière mise à jour). `push-drain.timeout` est une durée ISO 8601 ; la sortie ne contient que des nombres.
- **Notification T3, SC-NOTIF-032** : un chemin encodé vers `/internal/**` est refusé en 404 avec le corps standard, même avec le bon secret.
- **Gateway G0, revue du 22/12** : B1, B2, M1, M2 et M3 sont corrigés avant fusion. Limites alignées sur les valeurs par défaut de nginx : 8 Kio pour la ligne de requête, 32 Kio pour l’ensemble des en-têtes (Netty réglé à 40 Kio pour garder une marge). `ba1c117` applique aussi OpenRewrite aux tests : accepté, sans effet sur les assertions.
- **Notification T3, tests** : `CreateNotificationsRulesTest#nominal` et `#vanishedParent` sont faux (le stub de `receipts.record` n'écrit pas dans le journal attendu) : le stub écrit désormais `record`, assertions inchangées. `PushRetryOwnershipIT` : référence de méthode demandée par OpenRewrite. `notification-compose-check.sh` : liste fermée étendue et contrôles exacts sur `api` et `board` (26b0b87).
- **Notification T3, relais** : plusieurs relais concurrents sont permis (`SKIP LOCKED` et bail, N-ADR-13), pas de verrou global. Si l'ancien secret de board est égal à un secret d'identity, tout est refusé : retenu.
- **D-TESTS-2212, seconde extension** : `NotificationRoutingCompatTest` (l. 104), `NotificationRoutingT1CompatTest` (l. 106) et `ClaimFixedAddressCompatTest` (l. 204) comparent l'arbre JSON au lieu du texte brut, car Symfony échappe les accents. `RawBytesTargetTest` : le chemin `/api/boards/été/€` ne correspond à aucune tranche et part vers `api:80`, absent du test ; il devient `/api/boards/été€/cards`. Aucune assertion retirée.
- **Notification T3, purge (M1 de la revue)** : à corriger avant fusion, l'état final est daté dans `available_at` et la purge part de cette colonne ; nouveau test avec deux dates différentes.
- **Notification T3, écarts nommés** : clé JSON commençant par `\u0000` (200 au lieu de 400) et plus de 505 niveaux d'imbrication (400 au lieu de 200) : acceptés, board n'émet jamais ces corps. EN9 : Symfony répond en fait 200 à un `eventId` suivi d'un saut de ligne ; contrat et `notification-migration.md` à corriger.
- **Gateway, suite G1** : un POST `chunked` à bloc invalide atteint l'amont avec un corps vide. À corriger avant toute mise en service du gateway.
- **Incident du 22/12 (vers 13 h 45)** : un agent a envoyé par erreur 12 requêtes de sonde sur `127.0.0.1:8080`, donc sur la pile de production. Toutes ont été refusées (400, 401, 404, 414, 505). Aucune écriture attendue.
- **Notification T3, miroir des charges push** : la passe A3 tourne sans VAPID, donc cette comparaison ne s'exécute pas. Une passe avec VAPID est une **condition de bascule de T3**, pas de fusion (comme D-NOTIF-T2-5).

## 2026-12-22 : bascules de board
- **GO-PC conforme** (11:31 UTC) : `verify` code 0, V1–V8 à 0, 0 `ERROR`, `FAILED=0`, 0 redémarrage, empreintes de secrets égales. Le seul 5xx de la fenêtre est un 505 rendu par nginx lui-même à la sonde envoyée par erreur (`HTTP/9x`) : exception expliquée.
- **GO-T2 préparé, non lancé** : sauvegarde `dump-avant-t2.sql`, tableau de recette et référence `verify-t2` faits à 11:32 UTC. La commutation a été refusée par le contrôle d'autorisations de l'agent. À refaire si elle est lancée un autre jour : pré-contrôle, sauvegarde et référence.

## 2026-12-23 : surveillance des bascules board (décision de l'utilisateur)

- **À partir de T3, 1 h d'éveil de surveillance après T0, au lieu de 4 h, plus un essai réel de l'utilisateur dans l'application.** Question posée : « réduire la surveillance à 1 h, avec un essai de votre part ? » ; réponse : « Oui, 1 h avec essai ». Remplace le contrôle de T+4 h de D-T2T4-SURV et D-SURV-PC pour T3, T4 et T5. Critères d'arrêt et retours arrière inchangés.
- **T3** : essai fait par l'utilisateur (étiquettes, champ personnalisé, liste de tâches, cartes) : « tout fonctionne ».
- **T4** : essai fait dans le navigateur, session ouverte par l'utilisateur : commentaire, image collée et suppression conformes.
- **P4-T5 franchie (Paul)** : répétition du 23/12 (`docs/reviews/2026-12-23-board-t5-rehearsal.md`), aucun défaut de T5. Le 500 de Symfony relevé (MariaDB 1020 sur un déplacement de carte) est antérieur à T5 et hors de son périmètre.
- **Surveillance, extension (utilisateur : « Oui, je valide »)** : 1 h d'éveil et un essai valent aussi pour les bascules de notification et la mise en service de la gateway (U-G1-1).
- **Gateway, E9 (U-G1-3, utilisateur)** : blocage de 15 min après 10 échecs par e-mail ; compteur par adresse IP coupé pour l'instant. Révise Q-GW-1.
- **T5** : bascule faite par l'utilisateur le 23/12 ; essai de la corbeille (mise, restauration, suppression définitive) fait dans le navigateur avec son accord, conforme.

## 2026-12-23 : fin de l'attente après bascule (D-SURV-ESSAI)
- **Utilisateur** : « Oublie les 1h de surveillance si il n'y a pas de tests durant les 1h ».
- **Lecture du coordinateur, appliquée** : plus d'attente à durée fixe. Une tranche est conforme quand les contrôles à chaud **et** un essai réel dans l'application, fait après la bascule, sont verts, suivis d'un `check` complet (0 × 5xx, 0 `ERROR`, `FAILED=0`, `verify` code 0) lancé après l'essai. La tranche suivante peut alors partir.
- **Sans essai, la tranche n'est pas conforme**, quelle que soit la durée écoulée.
- Inchangés : une seule bascule à la fois, sauvegarde et retour arrière prêts, arrêt et retour au premier contrôle rouge. Un effet périodique (purge toutes les 6 h, envoi push) reste à constater, sans bloquer la suite.
- **Remplace** les échéances T+1 h, T+4 h, T+24 h et 48 h de tous les runbooks, plans et ordres de travail à venir (notification T1 à T3, attachment T1 à T4, gateway, import).
- **Board** T5 conforme (contrôle à T0+1 h et essai de la corbeille).

## 2026-12-24 : reprise après le redémarrage d'un service voisin (D-DNS, Paul)
- identity, board, import et attachment ne gardent jamais un échec de résolution DNS (0 s) et gardent une réussite 5 s. Les deux réglages (`networkaddress.cache.negative.ttl`, `networkaddress.cache.ttl`) sont posés en première ligne de `main`.
- Raison : Symfony résout les noms à chaque appel ; la JVM gardait l'échec 10 s et l'ancienne adresse 30 s (PR #93).
- notification et gateway ne sont pas concernés.
- Un test par service ; pas de module partagé.

## 2026-12-27 : décisions de Paul sur les lots parallèles
- **Gateway, P-G1-7** : `proxy_connect_timeout 5s` sur les 15 emplacements d'API, y compris en `legacy` ; SC-GW-020 accepte 502 ou 504 en 10 s au plus. **P-G1-8** : écart GD-5 (`nosniff` sur les 401 de la gateway) accepté.
- **Import T2** : Q-T2-1, 2, 4, 5 et 6 acceptées. M1 et M2 (verrous de `claimAll`) corrigés avant la bascule. Q-T2-3 (redirection de Trello vers un hôte de stockage) : à vérifier sur un vrai transfert, bloque la bascule.
- **Import T1** : un 503 de `POST /api/import/trello` dû à un import déjà en cours est compté à part ; les autres 5xx restent rouges. Répétition rejouée sur `main` avec import T2.
- **Attachment T1** : M2 non mesurée en S3, acceptée (sans utilité pour T1). M3 ou M6 non nulles bloquent ; dérogation seulement avec la référence d'une décision écrite, affichée par le script.
- **Attachment T4** : mineurs 1, 2 et 4 corrigés avant le déploiement commun ; l'image en service doit prouver qu'elle les contient. `STORAGE_INTERNAL_URL` est posée dès le déploiement commun.
- **DV-31 précisée** (attachment T4) : l'échéance de 2,5 s d'`inspect` est vérifiée entre deux clés seulement ; un appel au stockage isolé peut durer jusqu'aux délais S3. board abandonne à 3 s et rend 503, sans rien écrire ; l'inspection, en lecture seule, se termine sans destinataire. Comportement inchangé.
- **Filtre de formulaires** : coupé dans identity et board, comme dans les autres services. **Identity** : une inscription n'écrase jamais une ligne existante (`INSERT` seul).
- **SC-NOTIF-003** : critique ; test nommé écrit avant la fin de la migration, sans bloquer T3.

## 2026-12-28 : corps lus avant l'authentification, accès Internet d'import (Paul)
- **board, `POST` multipart authentifié** : 400 « JSON invalide. », alors que Symfony verrait un corps vide. Écart accepté : le front n'envoie que du JSON. Même écart accepté sur notification (`POST /api/push/test` et `/api/push/subscriptions`).
- **nginx** : corps limité à 2 Mo sur les routes de board et de notification (PR #109).
- **import-service** : accès Internet accordé par l'utilisateur. Question posée : « Autorisez-vous le service d'import à accéder à Internet pour joindre Trello ? » ; réponse, transmise par la session de coordination : « Oui ».

## 2026-12-28 : décisions de Paul
- **Attachment T4, original à lecture lente** (PR #106, A-ATT-27 point 3) : quand le téléchargement S3 a consommé le budget de 3 s, l'original déjà téléchargé est décodé quand même **si un décodeur est libre tout de suite**, sans aucune attente ; sinon, `null` comme avant. But : une image à lecture lente finit par avoir sa miniature, au lieu d'être retéléchargée à chaque appel. Un budget épuisé avant le téléchargement donne toujours `null`, sans téléchargement.
- **Gateway, mémoire** : `mem_limit` reste à 512 Mio ; 384 Mio n'a pas été mesuré.
- **Gateway figée** : sonde à la demande (`check-gateway.sh sonde`) acceptée, sans surveillance continue. Limite connue : une gateway figée reste en place, `/api/` attendant jusqu'à 300 s, tant que personne ne lance la sonde.
- **Gateway, parcours e2e absents** (attachment T3, notification T2, import T1 et T2) : écrits **avant** la bascule de la gateway.
- **Q7 précisée, redémarrage voulu** (Paul) : les 24 h sans redémarrage de Docker ou du Mac ne valent que pour un redémarrage **sans cause connue**. Après un redémarrage voulu et déclaré, des contrôles verts et un court essai suffisent, sans attente. Déclaration : `REDEMARRAGE_VOULU="AAAA-MM-JJ HH:MM"` (heure du Mac, deux au plus), lue par `precontrole.sh` : à 30 min près du dernier démarrage du démon, et de celui de la machine s'il a moins de 24 h ; `/api/health` à 200, `/api/boards` à 401, services sains. Un redémarrage postérieur non déclaré reste rouge.
- **U-G1-2 close** : `COMPOSE_PROFILES` n'est pas modifiée. La gateway est créée par son profil et revient avec Docker par `restart: unless-stopped` ([plan](../ops/plan-deploiement-gateway.md) §2).
- **Mémoire des répétitions d'import T2 (IT2-4)** : la limite de 90 % (921 Mio pour `attachment`) se juge sur la mémoire **anonyme** (`anon` de `memory.stat`, relevée en continu, maximum gardé), avec `oom_kill` à 0, aucun code 137 et aucun redémarrage. `memory.peak` compte le cache de fichiers, que le noyau reprend : il reste mesuré et affiché, sans juger. Raison : ce critère mesurait autre chose que le risque visé. Même règle pour `import` (1 229 Mio).

## 2026-12-28 : contrôle d'essai de notification T3 (D-NT3-CONFORME)
- 28/12/2026 : `check-notification-t3.sh essai` : `CONTROLE essai : CONFORME`, lancé le 28/12/2026 à 17:51:33 UTC, sortie collée par l'utilisateur. Bascule contrôlée : `T0=2026-12-28T17:47:35Z`.

## 2026-12-29 : contrôle d'essai d'import T1 (D-I1-CONFORME)
- 29/12/2026 : `check-import-t1.sh essai` : `CONTROLE essai : CONFORME`, sortie transmise par le coordinateur. Bascule contrôlée : `T0=2026-12-29T05:49:39Z`.
- Web : 1774 requêtes, 5xx 0 ; `/api/import` : 201 : 1, 400 : 1. `ERROR` : tous à 0. V-I1, V-I3, V-I4 et V-I7 à 0 ; `verify=check` d'import et de board : code 0.
- Essai : exports importés 1, dont par import-service 1 ; tableaux importés ouverts 1 ; exports refusés 1 ; « Vérifier » refusé (422) 1.

## 2026-12-29 : contrôle d'essai de la gateway (D-GW-CONFORME)
- 29/12/2026 : gateway basculée, `T0=2026-12-29T07:32:01Z` ; `check-gateway.sh essai` : `CONTROLE essai : CONFORME` vers 07:40 UTC, transmis par le coordinateur.

## 2026-12-29 : Q-T2-3 favorable (D-QT23)
- Trello ne redirige pas ses téléchargements sur les trois pièces essayées par l'utilisateur avec un vrai compte (bloc de `docs/ops/commandes-apres-dc.md` §8.1) : un classeur, une image et une présentation de 2024, chacun `statut 200` seul. Résultat transmis par le coordinateur ; ni adresse, ni nom de fichier, ni identifiant conservés ici.
- Conséquence : la liste des hôtes d'import-service reste `trello.com` et `api.trello.com` ; `TRELLO_REDIRECTION=verifiee` peut être posé pour `go-import-t2.sh`. Si Trello redirigeait un jour, le fichier finirait en échec visible `Téléchargement impossible (réseau)`, sans envoi du jeton ailleurs.

## 2026-12-29 : contrôle d'essai d'import T2 (D-I2-CONFORME)
- 29/12/2026 : `check-import-t2.sh essai` : `CONTROLE essai : CONFORME`, transmis par le coordinateur. Bascule contrôlée : `T0=2026-12-29T10:58:04Z`. Essai : transferts 1, fichiers copiés par import-service 1, « Laisser sur Trello » 1. Toutes les tranches et la gateway sont basculées.

## 2026-12-29 : retrait de Symfony sans délai de conservation (D-RETRAIT-SYMFONY)
- Décision de l'utilisateur, transmise par le coordinateur : « Pas besoin de conserver le projet Symfony vu que c'est encore en développement local. »
- Les délais de conservation (4 h après G2, 7 jours sans route vers `api:80`, image gardée 30 jours) tombent. Restent exigés : inventaire de ce qui dépend encore de Symfony, étiquette git avant le retrait de `backend/`, répétition en CI, sauvegarde de la base prouvée avant le geste de production.
- Hors de cette décision : les tables de Symfony (F4) et tout volume de données, conservés.

## 2026-12-29 : retrait de Symfony, décisions sur les lots R1 à R3 (D-RETRAIT-LOTS)
- **`Cache-Control`** : les services répondent `no-cache, no-store, max-age=0, must-revalidate` là où Symfony répondait `no-cache, private`. Accepté : plus strict, aucun usage du front n'en dépend. Les contrats figés comparent à cette valeur exacte des services ; l'en-tête n'est pas retiré de la comparaison.
- **Amont `api:80`** : la gateway le refuse pour la seule clé concernée, sert la famille par son service Java et écrit un WARN ; `web` refuse de démarrer avec un message qui nomme les clés et la réparation (`taskora-upstream web init --replace-api`).
- **`/api/health`** : public ; un jeton invalide y donne 200, et non plus 401.
- **Tests modifiés hors liste du §4.3** : `RoutingTableNginxParityTest`, `NginxRoutingOracleTest` (`/content` toutes méthodes), `NginxClaimListenerStaticTest`, et les tests `compat` de la gateway qui attendaient Symfony : accordés, dans un commit de tests séparé.

## 2026-12-30 : adresses fixes des services (D-AMONTS-FIXES)
- Demande de l'utilisateur, transmise par le coordinateur : les adresses par tranche héritées de la migration (`IDENTITY_UPSTREAM`, `BOARD_T1..T5_UPSTREAM`, `ATTACHMENT_T1..T4_UPSTREAM`, `NOTIFICATION_T1..T3_UPSTREAM`, `IMPORT_T1/T2_UPSTREAM`) sont supprimées.
- Adresses fixes dans `frontend/nginx.conf` (et dans la gateway). Le fichier d'amonts ne porte plus que `IDENTITY_WRITE_FREEZE`, `TRASH_PURGE_OWNER`, `API_GATEWAY_UPSTREAM` et `GATEWAY_LOGIN_LIMIT`.
- Un fichier d'avant est repris au démarrage, valeurs gardées conservées, adresses abandonnées quelle que soit leur valeur. Une ancienne ligne d'un `.env` est sans effet.
- Conséquences : on ne peut plus détourner une tranche seule (le seul secours est `API_GATEWAY_UPSTREAM=legacy`) ; `web` et `gateway` se mettent à jour ensemble ; une image `web` d'avant refuse le nouveau fichier (retour arrière : son `init --from-env`, voir docs/ci/README.md).

## 2026-12-30 : retrait de deux restes de la migration Symfony (D-RESTES-MIGRATION)
- Accord de l'utilisateur, transmis par Paul.
- `IDENTITY_WRITE_FREEZE` (gel des écritures d'identité) est retiré : le fichier d'amonts porte trois clés (`TRASH_PURGE_OWNER`, `API_GATEWAY_UPSTREAM`, `GATEWAY_LOGIN_LIMIT`). Un fichier à quatre clés est repris au démarrage ; `set` refuse la clé ; la variable d'environnement est sans effet. Les mentions du gel dans les ordres de travail antérieurs ne s'appliquent plus.
- L'outillage de mise à jour de `web` seul (`go-maj-web.sh`, sa répétition, ses gardes, sa page et `rehearsal-maj-web.yml`) est supprimé. Le compte rendu [2026-12-29](../reviews/2026-12-29-repetition-maj-web.md) reste comme historique.
