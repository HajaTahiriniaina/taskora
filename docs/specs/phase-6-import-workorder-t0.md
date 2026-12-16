# Ordre de travail — Phase 6, tranche T0 (socle d'import-service)

```
Fonctionnalité : import-service, tranche T0 (socle : service, schéma `import`, compte MariaDB, analyseur d'export Trello à la parité PHP, client Trello anti-SSRF hors exploitation, routage par défaut sur Symfony)
Spec : docs/specs/trello-import.md (SC-IMPORT-001 à 016, référence) ; cadrage docs/specs/phase-6-import-cadrage.md (IF1–IF24, EI1–EI10, §3 frontière, §4 schéma, §5 contrat, §6 R-I1–R-I8, §12 SC-IMPORT-017+) ; présent document (scénarios de T0)
Architecture : backend-hexagonal.md (§3, B-ADR-1, 2, 4, A-ATT-5, N-ADR-1, 3, 5, 7) ; nouvelle section « import-service » (I-ADR-n) à écrire par BackAli
Contrats : docs/contracts/openapi/import-service.yaml et import-service.internal.yaml (BackAli, étape 0) ; ajouts à board-service.internal.yaml et attachment-service.internal.yaml (publiés en T0, implémentés en T1/T2)
CI : docs/ci/requests/import-t0.md (nouveau fichier ; jobs import-service, import-security, import-quality, import-compat) — Manuel
Service(s) : import-service (services/import-service, nouveau) ; Symfony, board-service, attachment-service, frontend : aucun changement en T0
Branche : feat/import-t0 depuis main
0. BackAli       — §2 : I-ADR, contrats, oracle PHP, demandes CI ; avis de Manuel (§5)
1. BackTesteur   — §3 : tests rouges (commit test(import): tranche T0)
2. BackCodeur    — §4 : vert sans toucher aux tests (commit feat(import): tranche T0)
3. BackReviewer  — §6 ; boucle Codeur ↔ Reviewer (3 boucles au plus, puis remontée à BackAli)
4. Manuel        — §5 : service compose (profil `import`), compte MariaDB, routage par défaut, sortie Internet, jobs CI
5. BackAli       — recette, puis Paul — validation
```
Auteur : Paul, 16/12/2026. **Statut : prêt dès que D-IMP-1 à D-IMP-6 sont consignées** dans decisions.md. Le détail des classes de test est une proposition ; BackAli peut le redécouper sans retirer de scénario.

## 1. Prérequis et portes
T0 ne bascule **aucune** route : `IMPORT_T1_UPSTREAM` et `IMPORT_T2_UPSTREAM` valent `api:80`.

| Porte | Condition | Qui |
|---|---|---|
| P0-T0 | D-IMP-1 à 6 consignées | Paul |
| P1-T0 | étapes 1 à 4 vertes en local ; `./mvnw -B verify` complet (Spotless, Checkstyle, Nullness, OpenRewrite sans changement) ; revue sans bloquant ; intégrité des tests prouvée | Paul |
| P2-T0 | CI verte sur la PR ; jobs des autres services inchangés | Manuel, Paul |
| P3-T0 | image construite, service `import` démarré **non routé** dans la pile `taskora`, santé verte, aucun appel à Trello | Manuel, selon la règle d'accord en vigueur |

### 1.1 Propriété des fichiers
| Chemin | Propriétaire |
|---|---|
| `services/import-service/src/test/**`, oracle PHP (`src/test/resources/php-oracle/**`) | BackTesteur |
| `services/import-service/src/main/**`, `pom.xml` du module, module ajouté à `services/pom.xml` | BackCodeur (squelettes de signatures créés par BackTesteur) |
| `docker-compose*.yml`, `docker/mariadb/initdb.d/**`, `frontend/nginx.conf`, `frontend/docker/**`, `.github/**` | Manuel |
| `docs/contracts/**`, `docs/architecture/**`, `docs/ci/requests/import-t0.md` | BackAli |
| `docs/specs/**` | Paul |
| `services/board-service/**`, `services/attachment-service/**`, `backend/**` | **personne en T0** |

### 1.2 Interdits
- Ne jamais lire, afficher ni commiter `.env`, `backend/.env` ou un identifiant Trello réel. Les tests utilisent une clé et un jeton **synthétiques** au bon format.
- **Aucun appel à Trello réel** (ni test, ni CI, ni recette) : WireMock en HTTPS derrière un résolveur DNS de test injecté par le contexte de test (méthode de `PushGatewayIT`, N-ADR-3/5), jamais par une propriété lisible en exploitation.
- Aucun DDL sur `taskora` ; aucune interrogation des piles `taskora` et `taskora-e2e` ; piles jetables `-p taskora-import-t0-<usage>` sous le verrou Docker, `down -v` à la fin.
- Aucun appel réseau dans une transaction ; aucun test existant d'un autre service modifié.

## 2. Étape 0 — BackAli
1. **I-ADR** : I-ADR-1 structure hexagonale (`com.taskora.imports.{domain,application,adapter,config}`, `import` étant un mot réservé Java), JDBC, ni JPA ni Spring Data REST ; I-ADR-2 données et droits (D-IMP-1, cadrage §4.2) ; I-ADR-3 analyseur pur (`domain.trello`) produisant `TrelloImportCommand/v1` ; I-ADR-4 client Trello (Apache HttpClient 5 classique comme N-ADR-3 : résolveur DNS et `SSLContext` par client, liste blanche `trello.com`/`api.trello.com`, redirections HTTPS ≤ 3 dans la liste blanche, `Authorization` construit au dernier moment et jamais conservé, échéances : connexion 10 s, passe 45 s) ; I-ADR-5 `LegacyClock` copiée (identique à attachment, A-ATT-5) pour `date` ; I-ADR-6 configuration et refus de démarrer (secrets ≥ 32 caractères, URL internes) ; I-ADR-7 divergences voulues (EI1–EI7) et leur liste fermée.
2. **Contrats** : `import-service.yaml` (6 routes publiques, statuts et messages de trello-import.md §2) ; `import-service.internal.yaml` (aucune route servie) ; ajout, **publié seulement**, de `POST /internal/imports/trello` (board) et `POST /internal/imports/files` (attachment) avec le schéma de `TrelloImportCommand/v1`.
3. **Oracle PHP** : conteneur jetable depuis l'image `api`, `--network none`, sans base, sous verrou ; fonctions de la liste fermée : `TrelloImporter::norm`, `dateFromId`, tables `COLORS` et `BACKGROUNDS`, `historyEntries`, la fonction de réécriture des liens internes, `TrelloFileTransfer::isTrelloFileUrl`, `assertCredentials`, et la **projection de l'import complet** sur une base SQLite ou MariaDB jetable pour la fixture de référence (tableau rendu en JSON canonique) ; régénérable par `generate.sh`.
4. **Demandes CI** dans `docs/ci/requests/import-t0.md` (sur le modèle des jobs de notification : build, sécurité avec OWASP et Trivy, qualité, compat T0 = routage + oracle).

## 3. Scénarios de T0 et tests (BackTesteur)

### SC-IMPORT-017 — Aucune route basculée au démarrage (critique)
Voir le cadrage §12. Test : `ImportRoutingCompatTest#t0AllOnSymfony` (compat, pile jetable).

### SC-IMPORT-018 — Analyseur à la parité PHP (critique)
Voir le cadrage §12. Tests : `TrelloNameNormalizerOracleTest`, `TrelloColorsOracleTest`, `TrelloDateFromIdOracleTest`, `TrelloHistoryMappingOracleTest`, `CardLinkRewriterOracleTest`, `TrelloImportParserFixtureTest` (fixture de référence de SC-IMPORT-001 → commande attendue, champ à champ).

### SC-IMPORT-028 — Validation de l'export (critique)
Étant donné un fichier absent, de 20 Mio + 1 octet, un texte non JSON, `[]`, un JSON sans `lists`, un `name` tableau, une carte `idShort: "x"`, une `due` invalide
Quand l'analyseur les reçoit
Alors les messages exacts d'IF4 ; EI2 : 400 `Ce fichier n'est pas un export JSON de tableau Trello.` pour les types inattendus et la date invalide ; aucune commande produite
Validation : unitaire, API (contrôleur seul, port de board doublé) [back] — Acceptation : messages exacts, port jamais appelé

### SC-IMPORT-029 — Numérotation et `card_seq` (critique, E14, EI3)
Étant donné les exports de SC-IMPORT-002 et un export avec deux cartes `idShort` 7
Quand l'analyseur produit la commande
Alors numéros 1..248, 249 pour la carte sans `idShort`, `cardSeq` = 249, `nextCardNumber` = 250 ; la seconde carte 7 reçoit le numéro libre suivant
Validation : unitaire + oracle (cas sans doublon) [back] — Acceptation : numéros exacts

### SC-IMPORT-030 — Liste blanche et anti-SSRF du client (critique, SC-IMPORT-012, SC-IMPORT-026)
Étant donné les URL et redirections de SC-IMPORT-012 et un nom de la liste blanche résolu vers 10.0.0.1 par le résolveur de test
Quand le client les télécharge
Alors aucune connexion n'est ouverte hors liste blanche ni vers une adresse privée ; `Authorization` n'est envoyé qu'à `trello.com`/`api.trello.com`
Validation : unitaire (`isTrelloFileUrl` contre l'oracle), intégration (WireMock HTTPS + résolveur de test), sécurité [back] — Acceptation : 0 connexion hors liste

### SC-IMPORT-031 — Identifiants Trello jamais conservés (critique, SC-IMPORT-008)
Étant donné une clé et un jeton synthétiques uniques
Quand on joue `check`, un téléchargement réussi, un 401, un 429, une erreur réseau, une exception interne
Alors ni la clé ni le jeton n'apparaissent dans les journaux capturés, les exceptions, les réponses, ni dans `toString` d'aucun objet du domaine
Validation : sécurité [back] — Acceptation : 0 occurrence

### SC-IMPORT-032 — Rapport du client Trello (critique, SC-IMPORT-007, 010, 011)
Étant donné un Trello simulé répondant 200, 401, 404, 429 (`Retry-After` 30, 600, absent), 500, `Content-Length` 150 Mio, flux sans longueur au-delà de 100 Mio, coupure réseau, délai
Quand le client télécharge ou vérifie
Alors les résultats typés attendus (succès, jeton refusé → 422, introuvable, refusé(n), débit limité(30|60|10), trop gros, réseau) ; EI5 : flux coupé à 100 Mio + 1 ; EI7 : `check` en panne réseau → 502
Validation : intégration (WireMock) [back] — Acceptation : résultats et messages exacts

### SC-IMPORT-033 — Compte MariaDB minimal, schéma `taskora` intact (critique)
Étant donné `db-init` rejoué sur une base jetable
Quand on lit les droits du compte `import`
Alors exactement ceux du cadrage §4.2 (et rien sur les autres tables) ; empreinte du schéma `taskora` inchangée ; Flyway ne crée que le schéma `import`
Validation : intégration [back], CI [Manuel] — Acceptation : liste exacte

### SC-IMPORT-034 — Refus de démarrer sur une configuration invalide (critique)
Étant donné un secret interne absent ou court, une URL interne invalide, un compte sans droits
Quand le service démarre
Alors il refuse avec un message sans valeur secrète
Validation : intégration [back] — Acceptation : code de sortie ≠ 0, journal sans secret

### SC-IMPORT-035 — Architecture hexagonale (critique)
ArchUnit : domaine sans Spring ni JDBC ni réseau ; seul `adapter.out.trello` ouvre des connexions ; aucun appel réseau dans `..application.tx..` ; `org.apache.hc` confiné à l'adaptateur Trello. Test : `ArchitectureTest`.

### SC-IMPORT-036 — Conteneur et réseaux (important)
Utilisateur non root dédié (uid 10005), système de fichiers en lecture seule (sauf tmp borné à 2 × 105 Mio), `cap_drop ALL`, `no-new-privileges`, réseau `backend` + `import-egress` par surcouche, aucun port publié, `mem_limit` et `memswap_limit` égaux (valeur mesurée par Manuel).
Validation : CI (`import-compose-check.sh`) [Manuel] — Acceptation : contrôles verts

## 4. Code (BackCodeur)
Module `services/import-service` (copie du squelette de notification : parent, profils `compat`, `quality`, seuils JaCoCo inchangés) ; analyseur pur ; client Trello ; persistance `trello_import_file` (lecture, mise à jour de statut) et `import.file_claim` ; aucune route servie en T0 (les contrôleurs existent derrière le routage par défaut et sont testés en MockMvc seulement).

## 5. Infrastructure (Manuel)
Service compose `import` (profil `import`, non activé par défaut) ; compte et schéma dans `10-taskora-init.sh` (variable `IMPORT_DB_PASSWORD`, absent → compte non créé, comme `attachment`) ; clés `IMPORT_T1_UPSTREAM`, `IMPORT_T2_UPSTREAM` dans la liste fermée de `taskora-upstream` (valeurs `api:80 | import:8080`, défaut `api:80`) et emplacements nginx du cadrage §7 ; surcouche `docker-compose.import-egress.yml` ; jobs CI de `docs/ci/requests/import-t0.md` ; test de routage nouveau dans les deux sens. **Aucun changement de l'écoute 8088 en T0.**

## 6. Revue (BackReviewer)
Outils habituels (Sonar, Checker Framework, Spotless, OpenRewrite, Checkstyle) ; intégrité : `git diff <commit test>..HEAD -- services/import-service/src/test` vide ; recherche des identifiants synthétiques dans tous les journaux de la CI ; rapport `docs/reviews/<date>-import-t0.md`.

## 7. Critères de sortie de T0
Scénarios critiques SC-IMPORT-017, 018, 028 à 035 couverts par au moins un test vert ; oracle régénérable ; aucune divergence non nommée ; CI verte ; revue sans bloquant ; traceability.md mise à jour par Paul.

## 8. Estimation
Étape 0 : 1 passe BackAli. Tests : ~25 classes. Code : ~2 500 lignes (analyseur ~900, client ~500, persistance ~300, configuration ~300). CI : 4 jobs copiés de notification. Ordre de grandeur : comparable à T0 de notification.
