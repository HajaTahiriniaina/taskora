# Cadrage de la gateway et fin de la cohabitation (phase 7)

Auteur : Paul, 16/12/2026. Statut : **proposé**. Rien n'est routé par ce document ; toute bascule exige les critères du §8 et le go prévu par la règle en vigueur.
Références : [backend-hexagonal.md](../architecture/backend-hexagonal.md) §2 (rôle de `gateway`), A1, B-ADR-2 ; [decisions.md](decisions.md) (E9, U3, U6, U21, P-T3-1, D-T5-5) ; [identity.md](identity.md) SC-IDENT-027 ; `frontend/nginx.conf` ; `frontend/docker/taskora-upstream`. Ordre de travail de la première tranche : [phase-7-gateway-workorder-g0.md](phase-7-gateway-workorder-g0.md).

## 1. Rôle de la gateway

Le §2 de backend-hexagonal.md la définit ainsi : point d'entrée unique de `/api/**`, avec routage, validation JWT, limitation de débit et CORS, sans données propres. Socle : Spring Cloud Gateway du train **2026.0.0**, importé dans le BOM du parent `services/pom.xml` et aligné sur Spring Boot 4.2.0 (§7).

Ce qu'elle ne fait pas :
- **Émission de jetons.** Les jetons restent émis par identity-service.
- **Logique métier ou contrôle d'accès aux tableaux.** Ils restent dans chaque service (règle « JWT validé par la gateway **et** chaque service »).
- **Diffusion des fichiers et contenu statique.** `/uploads/**` et le front Angular ne passent pas par elle.

## 2. État actuel du routage (faits, `origin/main` au 16/12/2026)

- **Écoute publique 80 de `web` (nginx).** Elle sert le statique Angular, `/push-sw.js`, `/manifest.webmanifest` et `^~ /uploads/` (vers `$upstream_attachment_t1`). Pour `/api/**`, elle applique des expressions par tranche, déclarées avant `location /api/` :
  - identity : `/api/auth/`, `= /api/me`, limite de 64 Kio, ~~gel d'écriture `IDENTITY_WRITE_FREEZE`~~ (retiré, D-RESTES-MIGRATION) ;
  - board T1 à T5 ;
  - attachment T1 (`/content` en GET et HEAD par `map`), T2 (105 Mio, délais de 300 s) et T3 (`/preview`, 300 s) ;
  - notification T1 (`/api/notifications`) et T2 (`/api/push`) ;
  - tout le reste vers Symfony (`api:80`) : import Trello (`/api/import/**`, `/api/boards/{id}/trello-files/**`), `/api/health` et les routes non migrées.
- **Amonts.** Le fichier persistant du volume `web_upstreams` est piloté par `taskora-upstream set|show`, avec une liste fermée de clés : `IDENTITY_UPSTREAM`, `BOARD_T1..T5_UPSTREAM`, `ATTACHMENT_T1..T4_UPSTREAM`, `NOTIFICATION_T1..T3_UPSTREAM`, `IDENTITY_WRITE_FREEZE`, `TRASH_PURGE_OWNER`. La commutation se fait à chaud, sans recréer de service.
- **Écoute interne 8088.** Seule `= /internal/invitations/claim` est relayée (U14). Le test `NginxClaimListenerStaticTest#onlyClaimIsRelayed` le fige. Les emplacements de stockage (attachment T4) et `/internal/notifications` (notification T3) y seront ajoutés avec l'autorisation écrite qui amende ce test.
- **CORS.** Il n'existe aujourd'hui ni CORS ni NelmioCors dans Symfony, ni en-tête dans nginx. Tout est servi sur la même origine, `localhost:8080`.
- **Jetons.** Ce sont des RS256 sans `kid`, avec une paire de clés unique (volume `jwt_keys`). Chaque service Java valide avec une copie du filtre `LexikCompatibleJwtFilter` (identity, puis board, attachment et notification), tenue équivalente par la table de cas SC-IDENT-010 / SC-BOARD-020.

## 3. Position de la gateway

Voir la décision DP-GW-1 au §11. Position proposée : **derrière nginx**. `web` reste l'écoute publique et garde :
- le statique, `/uploads/` (attachment, en flux, 301/302) et les en-têtes de sécurité (`nosniff`, CSP) ;
- les limites de corps par famille de routes (105 Mio pour les envois) ;
- l'écoute interne 8088.

Seul `location /api/` (et les expressions de tranche, retirées en G2) envoie vers `gateway:8080`. La gateway route alors par prédicats de chemin et de méthode vers `identity`, `board`, `attachment`, `notification`, puis `import` quand ce service existera, et sinon vers `api:80` tant que Symfony vit.

La bascule vers la gateway réutilise le mécanisme existant : une clé `API_GATEWAY_UPSTREAM` ∈ {`legacy`, `gateway:8080`} est ajoutée à la liste fermée de `taskora-upstream`. Avec `legacy`, nginx garde les expressions de tranche. Avec `gateway:8080`, `location /api/` et les expressions de tranche pointent toutes vers la gateway. Le retour arrière tient en une commande.

## 4. Points reportés « avec la gateway » (repris)

| Réf. | Origine | Proposition | Tranche |
|---|---|---|---|
| E9 / SC-IDENT-027 | U3 : « E9 sera traité avec la gateway » | `POST /api/auth/login` : 429 `{"error":"Trop de tentatives de connexion. Réessayez plus tard."}`, en-tête `Retry-After` en secondes. Seuils : 10 échecs par IP **et** par e-mail normalisé, sur une fenêtre glissante de 15 min. Un succès remet le compteur de l'e-mail à zéro. Compteurs en mémoire de la gateway (une seule instance) ; c'est une limite à revoir si l'on passe à plusieurs instances (Redis). L'inscription est limitée à 20 par IP et par heure | G1 (activable par interrupteur, désactivé au premier passage) |
| U21 / P-T2-3 | Borne de corps reportée après la bascule | Corps JSON des routes métier hors envois de fichiers : 413 `{"error":"Corps de requête trop volumineux."}` au-delà de **2 Mio**. Ne s'applique ni aux routes multipart d'attachment (105 Mio, inchangé), ni à l'import Trello (limite de l'import inchangée, voir trello-import.md), ni à identity (64 Kio dans nginx, inchangé) | G2 |
| P-T3-1 | Coupe de `q` des archives | Aucune coupe à la gateway. La coupe à 100 points de code reste côté front ; elle passera côté board-service après le retrait de Symfony (G3), quand la parité ne sera plus requise | G3 (board) |
| B-ADR-2 | Duplication du filtre JWT | Extraction dans un module Maven `services/security-jwt` (bibliothèque, sans Spring Boot auto-configuré), utilisé par la gateway puis par chaque service. Les copies existantes ne sont remplacées qu'une à une, chacune dans sa propre PR, avec sa table de cas inchangée. **Aucun test existant n'est modifié** pour cela : les tests des services restent verts sur la bibliothèque | G0 (module + gateway), puis un lot par service |
| A1 point 4 | JWKS / `kid` | Endpoint interne `GET /internal/jwks.json` d'identity, sur le réseau backend seulement, non publié par nginx. Il expose la clé publique courante avec `kid` = empreinte SHA-256 (RFC 7638). La gateway valide avec la clé du `kid` et accepte l'absence de `kid` (jetons en cours, 7 jours) tant que la rotation n'est pas faite. **La rotation elle-même est hors phase 7** | G1 (lecture), rotation plus tard |

## 5. Contrat d'erreurs à la gateway

La gateway ne doit introduire **aucune** forme d'erreur nouvelle pour une route servie par un amont. Elle relaie statut, en-têtes et corps à l'identique.

Erreurs qu'elle émet elle-même :
- **401 (jeton absent ou invalide)** : forme Lexik exacte, `{"code":401,"message":"JWT Token not found"}` / `"Invalid JWT Token"` / `"Expired JWT Token"`. Elle porte `Content-Type: application/json` sans charset, `Cache-Control: no-cache, private` et `WWW-Authenticate: Bearer` (alignement TK-1, D-TK1-1). Les routes publiques (`/api/auth/register`, `/api/auth/login`, `/api/health`) ne sont pas filtrées.
- **404 sur une route inconnue sous `/api`** : la gateway ne répond pas elle-même. Elle relaie vers l'amont par défaut (Symfony tant qu'il vit, puis la réponse `{"error":"Ressource introuvable."}` après G3). Les divergences D-TK1-1 restent acceptées.
- **429 et 413** : format `{"error":"…"}` (§4).
- **502, 503, 504 (amont indisponible ou délai dépassé)** : `{"error":"Erreur interne du serveur."}` avec le statut d'origine. Aucun détail interne (nom d'hôte, trace).

Règle de validation JWT : **défense en profondeur, pas de délégation**. La gateway refuse tôt les jetons invalides, mais chaque service garde son filtre. Aucun en-tête d'identité (`X-User-Id`) n'est injecté ni accepté : un en-tête de ce nom venant du client est supprimé.

## 6. Fin de la cohabitation

| Étape | Contenu | Prérequis |
|---|---|---|
| F1 — retrait des amonts Symfony (G2) | Toutes les clés de tranche valent leur service Java ; les expressions de tranche sont retirées de nginx ; `location /api/` → gateway. La gateway n'envoie plus vers `api:80` que l'import Trello, jusqu'à import-service | toutes les tranches de board (T1–T5), d'attachment (T1–T4) et de notification (T1–T3) basculées et conformes ; import-service T1 et T2 basculés, sinon l'import reste la seule route Symfony |
| F2 — endpoints internes transitoires | Suppression de `/internal/invitations/claim` côté Symfony (identity appelle board par l'adresse fixe), de `/internal/storage/*` (attachment T4), de `/internal/notifications` côté Symfony (notification T3), et des secrets correspondants (`INTERNAL_SECRET_*_TO_SYMFONY`) | F1 conforme à T+4 h |
| F3 — retrait de Symfony (D-T5-5, G3) | Arrêt du service `api`. Son image est conservée 30 jours pour le retour arrière. Le code `backend/` est archivé (étiquette git) puis retiré du dépôt dans une PR séparée | F2 ; 7 jours sans route vers `api:80` (journal de la gateway) |
| F4 — tables partagées (U6) | Déplacement des tables `taskora.*` vers les schémas propres de chaque service (`RENAME TABLE taskora.x TO board.x`, atomique en MariaDB), puis droits recalculés et projection `taskora.user` (A9/B-ADR-10) supprimée. **Irréversible sans sauvegarde** : dump complet obligatoire avant, et une seule table par opération | F3 ; cadrage dédié (hors G0) |

## 7. Tranches

| Tranche | Contenu | Écrit | Routé | Retour arrière |
|---|---|---|---|---|
| **G0 — socle** | Module `services/gateway` (Spring Cloud Gateway), routes par prédicats vers les services et `api:80`, module `services/security-jwt`, filtre 401 Lexik, relais transparent des erreurs, suppression des en-têtes d'identité entrants, santé et métriques, image Docker durcie (non-root, système de fichiers en lecture seule, `cap_drop ALL`), profil compose `gateway` non activé | rien | **rien** | sans objet |
| **G1 — gateway en coupure** | Clé `API_GATEWAY_UPSTREAM` ; avec `gateway:8080`, tout `/api/**` passe par la gateway, qui route **chaque famille vers l'amont actuellement en service** (elle lit les mêmes valeurs d'amonts que nginx, voir DP-GW-3). E9 livré derrière un interrupteur, désactivé au premier passage, puis activé par une commutation séparée. JWKS en lecture | rien (compteurs en mémoire) | `/api/**` | `taskora-upstream set API_GATEWAY_UPSTREAM=legacy` |
| **G2 — retrait des amonts Symfony** | F1 et la borne de 2 Mio (U21) | rien | idem | réactivation des expressions de tranche (image `web` précédente étiquetée) |
| **G3 — retrait de Symfony** | F2, F3, puis P-T3-1 côté board | suppression de code | idem | image `api` conservée 30 jours, `up -d --no-deps api` et clés remises à `api:80` |

L'ordre par rapport aux autres migrations : G0 se développe dès maintenant, sans effet sur l'exploitation. G1 vient après la dernière tranche de notification et d'attachment basculée (une seule tranche en surveillance à la fois, règle D-NOTIF-9). G2 vient après import-service.

## 8. Bascule, surveillance, répétition

- **Critères de chaque bascule.** Scénarios critiques de la tranche `validé` dans traceability.md ; répétition RB0–RB9 réussie sur une pile jetable `-p taskora-gw-rehearsal` (sondes 10/s sur au moins une route par famille, commutation aller et retour, 0 × 5xx, ≤ 5 sondes sans réponse par route) ; `verify=baseline` des quatre services à T-10 min.
- **Commutation.** `taskora-upstream set API_GATEWAY_UPSTREAM=gateway:8080` puis `show`. Vérification à chaud à T0+1 min (parcours de recette sur chaque famille, 401 anonyme comparé octet pour octet avec l'avant). `verify=check` de chaque service à T+1 h et T+4 h. Règle d'arrêt : une 5xx servie par la gateway, ou un invariant en hausse.
- **Retour arrière.** La même commande, avec `legacy`. Il n'y a ni donnée à recopier ni compteur à reprendre. LIFO : G2 avant G1.
- **Spécificité de RB.** Le miroir « avec ou sans gateway » rejoue le corpus compat de chaque service à travers la gateway et directement, et compare statut, en-têtes utiles et corps à l'octet près (SC-GW-002).

## 9. Risques

1. **Altération silencieuse des réponses** : en-têtes réécrits (`Content-Length`, `Transfer-Encoding`, `Cache-Control`, `Location` des 301/302), encodage des chemins (`%2F`, `[`, `]` : U22), corps re-sérialisés. Parade : relais en flux sans décodage du corps, `Location` jamais réécrit, miroir SC-GW-002.
2. **Double validation JWT divergente** (horloge, `alg`). Parade : un seul module `security-jwt` et la même table de cas.
3. **Point de défaillance unique.** Parade : la santé de la gateway conditionne la commutation, et le retour arrière se fait par une commande nginx.
4. **Latence** : un saut réseau de plus. Parade : NF-GW-1.
5. **E9 trop agressif** (faux positifs derrière un NAT). Parade : interrupteur séparé et seuils configurables ; la sortie de 429 est journalisée (IP tronquée, e-mail haché).
6. **F4 irréversible** : sauvegarde et cadrage dédié.

## 10. Scénarios

### SC-GW-001 — Routage par famille (critique)
Étant donné la gateway commutée (G1)
Quand une requête arrive sur une route de chaque famille (identity, board T1–T5, attachment T1–T3, notification T1–T2, import, health)
Alors elle est servie par l'amont que nginx aurait choisi pour la même valeur d'amont
Limites : `/api/notificationsX`, `/api/boards/1/trello-files/x`, `/api/attachments/1/content` en POST (reste Symfony, A-ATT-18)
Validation : intégration (WireMock par amont), compat (pile jetable, marqueur `X-Taskora-Backend`) — Acceptation : table de routage nginx ↔ gateway identique sur 100 % des chemins du corpus

### SC-GW-002 — Transparence des réponses (critique)
Étant donné une requête du corpus compat de chaque service
Quand elle passe par la gateway puis directement
Alors statut, corps (octets), `Content-Type`, `Cache-Control`, `Location`, `Content-Disposition`, `Allow` et `WWW-Authenticate` sont identiques
Limites : 301/302, 204 sans corps, HEAD, corps de 100 Mio en flux, chaîne de requête non décodable (U19, U22)
Validation : compat [back] — Acceptation : 0 écart hors liste nommée

### SC-GW-003 — 401 Lexik à la gateway (critique)
Étant donné une route protégée
Quand le jeton est absent, mal formé, signé par une autre clé, `alg` ≠ RS256 ou expiré
Alors 401 au format Lexik avec les en-têtes TK-1, sans appel à l'amont
Validation : unitaire et sécurité [back], table de cas SC-IDENT-010 — Acceptation : mêmes octets que identity-service sur toute la table

### SC-GW-004 — Routes publiques non filtrées (critique)
`/api/auth/register`, `/api/auth/login` et `/api/health` passent sans jeton, et un jeton invalide n'y change rien
Validation : API [back]

### SC-GW-005 — En-têtes d'identité entrants supprimés (critique, sécurité)
Étant donné une requête portant `X-User-Id`, `X-Forwarded-User` ou `X-Internal-Secret`
Alors ces en-têtes n'atteignent jamais l'amont
Validation : sécurité [back] — Acceptation : WireMock ne voit aucun de ces en-têtes

### SC-GW-006 — Aucun accès à l'interne (critique, sécurité)
`/internal/**` et `/api/internal/**` ne sont jamais routés par la gateway (404 de l'amont par défaut, comme aujourd'hui)
Validation : sécurité [back]

### SC-GW-007 — Limitation des connexions, E9 (important)
Étant donné l'interrupteur actif
Quand 10 échecs de connexion se suivent pour la même IP ou le même e-mail en moins de 15 min
Alors la 11e tentative reçoit 429 avec `Retry-After`, sans appel à identity, et un succès remet le compteur de l'e-mail à zéro
Limites : interrupteur inactif → aucun 429 ; e-mail en casse différente = même compteur
Validation : unitaire (horloge injectée), API [back] — Acceptation : seuils exacts aux bornes 10/11

### SC-GW-008 — Borne de corps de 2 Mio, U21 (important, G2)
Un corps JSON de 2 Mio + 1 octet → 413 `{"error":"Corps de requête trop volumineux."}` ; exactement 2 Mio → relayé ; multipart d'attachment et import non concernés
Validation : API [back]

### SC-GW-009 — Amont indisponible (important)
Un amont arrêté ou trop lent → 502 ou 504 `{"error":"Erreur interne du serveur."}`, sans nom d'hôte ni trace ; les autres familles ne sont pas affectées
Validation : intégration [back]

### SC-GW-010 — Retour arrière sans effet (critique)
`API_GATEWAY_UPSTREAM=legacy` → nginx route comme avant G1, 0 × 5xx, ≤ 5 sondes sans réponse par route
Validation : répétition RB [Manuel]

### SC-GW-011 — Journaux sans secret (important)
Ni `Authorization`, ni corps, ni e-mail en clair, ni secret interne dans les journaux de la gateway
Validation : sécurité [back], RB8 [Manuel]

### SC-GW-012 — e2e à travers la gateway (critique avant G1)
La suite Playwright complète (`@identity`, `@board`, `@attachment`, `@notif`) est verte avec `API_GATEWAY_UPSTREAM=gateway:8080`
Validation : e2e [front]

### SC-GW-013 — JWKS (secondaire)
`GET /internal/jwks.json` d'identity expose la clé publique avec `kid` RFC 7638 ; la gateway accepte les jetons avec ou sans `kid`
Validation : API [back]

## 11. Décisions de Paul proposées

| Réf. | Décision proposée | Motif | Alternative écartée |
|---|---|---|---|
| DP-GW-1 | Gateway **derrière nginx** ; nginx garde le statique, `/uploads`, les limites de corps et l'écoute 8088 | `/uploads` est en flux et public (E5) ; nginx porte la CSP et les limites déjà testées ; commutation et retour arrière en une commande, sans recréer `web` | Remplacer nginx : il faudrait réécrire le statique, la CSP, les limites et 8088, avec un retour arrière par recréation de conteneur |
| DP-GW-2 | Validation JWT à la gateway **et** dans chaque service, module commun `security-jwt` | Défense en profondeur ; une seule implémentation, au lieu de quatre copies | Confiance dans un en-tête injecté par la gateway (contournement si un service est joignable directement) |
| DP-GW-3 | En G1, la gateway lit ses amonts dans le **même fichier persistant** que nginx (volume `web_upstreams` monté en lecture seule, relu à chaud) | Une seule source de vérité : `taskora-upstream set` commute nginx et la gateway ensemble, et les runbooks existants restent valables | Une configuration propre à la gateway, qui risque de diverger de nginx pendant les bascules restantes |
| DP-GW-4 | E9 : 10 échecs / 15 min par IP et par e-mail, compteurs en mémoire, interrupteur séparé | Une seule instance ; pas de nouveau composant (Redis) | Redis ; ou limite par IP seule (contournable en changeant d'e-mail) |
| DP-GW-5 | La borne de 2 Mio (U21) arrive en G2 et non en G1 | G1 doit être un pur relais (parité), pour que son retour arrière soit trivial | La borne dès G1, qui mélangerait parité et changement de comportement |
| DP-GW-6 | Pas de CORS (même origine), et aucun en-tête CORS émis | Parité : aucun CORS aujourd'hui ; ouvrir CORS élargirait la surface | Activer CORS par anticipation |
| DP-GW-7 | F4 (déplacement des tables) sort de la phase 7 et fait l'objet d'un cadrage dédié | Opération irréversible, sans lien avec le routage | La faire dans G3 |

## 12. Exigences non fonctionnelles

- **NF-GW-1, latence.** La gateway ajoute au plus **5 ms en p95** et 15 ms en p99, mesurés sur la même pile jetable, avec et sans elle, sur les routes de lecture des quatre services (1 000 requêtes par série, 2 tours). Critère bloquant de G1.
- **NF-GW-2, mémoire.** `mem_limit` est fixé à 1,3 × le pic mesuré sous charge, avec `memswap_limit` égal.
- **NF-GW-3, flux.** Aucun corps n'est mis en tampon au-delà de 64 Kio. Un envoi de 100 Mio traverse la gateway avec une mémoire stable (± 32 Mio).
- **NF-GW-4, sécurité.** Image non-root, système de fichiers en lecture seule, `cap_drop ALL`, `no-new-privileges`, réseau `backend` seul, aucun port publié ; Trivy HIGH/CRITICAL corrigeables = 0 ; OWASP Dependency-Check.
- **NF-GW-5, disponibilité.** Démarrage en moins de 10 s, santé `/actuator/health` interne seulement.

## 13. Questions qui exigent l'utilisateur

- **Q-GW-1** : seuils E9 (10 échecs / 15 min) acceptables, ou préférence pour d'autres valeurs ? Effet visible par les utilisateurs.
- **Q-GW-2** : F3 retire le code `backend/` du dépôt (après étiquette d'archive). Accord sur le principe et sur la durée de conservation de l'image `api` (30 jours proposés) ?
