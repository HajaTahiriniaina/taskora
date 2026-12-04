# Revue : tests des divergences acceptées U19 et U22 (board-service, Tomcat réel)

- Date : 2026-12-04. Relecteur : BackReviewer.
- Branche : `test/board-ecarts-tomcat`. Commit des tests : `6ec9afaba99a022a0e74f41fa79f4f87d81ed501` (parent `c56ced0`).
- Demande d'origine : [livraison T2, §9.4](2026-12-03-board-t2-livraison-paul.md). Décisions : U19 et U22 dans [decisions.md](../specs/decisions.md).

## 1. Verdict

**ACCEPTÉ.** Aucun point bloquant. Les trois demandes du §9.4 sont couvertes sur les deux routes, et chaque famille de tests échoue quand le comportement qu'elle fige change (§4).

## 2. Résultats des outils

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Classe ciblée, état final | `./mvnw -B -ntp -pl board-service -am clean verify -Dit.test=TomcatQueryDivergenceIT -Dtest=NONE … -Djacoco.skip=true` (conteneur `eclipse-temurin:25-jdk`, Testcontainers) | vert | 24 tests, 0 échec, 0 erreur, 0 ignoré |
| Formatage (Spotless) | `./mvnw -B -ntp -pl board-service -am -Pquality clean verify -DskipTests -DskipITs -Djacoco.skip=true` | vert | 0 |
| Style (Checkstyle Google) | même commande | vert | 0 violation (sources de test hors contrôle, voir m6) |
| Nullité (Checker Framework) | même commande (226 sources principales) | vert | 0 erreur (porte sur `src/main` seulement) |
| Refactorings (OpenRewrite) | `./mvnw -B -ntp -pl board-service -am test-compile rewrite:dryRun` | vert | aucun changement proposé |
| Tests complets | `verify` complet, **lancé par BackTesteur, non rejoué ici** | vert selon BackTesteur | surefire 1588/0/0/0, failsafe 2101/0/0/0 |
| Couverture (JaCoCo) | non mesurée ici (`-Djacoco.skip=true`) | non rejoué | aucun code de production modifié |
| SonarQube | non lancé : aucune instance jetable dans cette revue, les autres piles Docker sont hors périmètre | **non exécuté** | non mesuré |
| OWASP Dependency-Check | non lancé : aucun `pom.xml` ni dépendance modifié | **non exécuté** | non mesuré |

## 3. Couverture des demandes du §9.4

Routes : `GET /api/lists/{id}/cards` et `GET /api/boards/{id}/cards`, avec le jeton d'un membre. 24 cas.

| Demande | Test | Cas | Assertions |
|---|---|---|---|
| Crochets bruts (`cf[1]=b`, `cf[1][]=b`, `cf[2301]=acme`) | `rawBracketsAreRefusedByTomcat` | 6 | statut 400 exact (donc jamais 5xx), page HTML de Tomcat sans `"error"`, empreinte des données inchangée, lecture normale 200 ensuite |
| Témoin : crochets encodés | `encodedBracketsAreAccepted` | 2 | 200, JSON |
| Ligne de requête de plus de 8 Kio (`q` de 9 000 octets) | `requestLineOverEightKibIsRefusedByTomcat` | 2 | mêmes assertions de refus, aucune écriture, 200 ensuite, témoin à 5 000 octets : 200 |
| U19, chaîne indécodable (7 variantes) | `undecodableQueryStringIsAnInvalidParameter` | 14 | statut 400, JSON, corps exactement `{"error":"Paramètre invalide."}`, aucune écriture, 200 ensuite |

## 4. Preuve par mutations

Modifications temporaires, une à la fois, jamais commitées. Après chacune : `git checkout -- <fichier>`, puis arbre propre vérifié (`git status`, ou `git status --short` entre deux mutations enchaînées). Seule la classe ciblée a été lancée.

| # | Mutation | Résultat (sur 24) | Échec observé |
|---|---|---|---|
| A | `application.yml` : `server.tomcat.relaxed-query-chars: "[,]"` | **6 échecs** (`rawBracketsAreRefusedByTomcat`, 3 requêtes × 2 routes) | réponse applicative (liste de cartes en JSON) au lieu du 400 |
| B | `application.yml` : `server.max-http-request-header-size: 64KB` | **2 échecs** (`requestLineOverEightKibIsRefusedByTomcat`, 2 routes) | réponse applicative au lieu du 400 |
| C1 | `DomainMessages.INVALID_PARAMETER` changé en « Paramètre incorrect. » | **14 échecs** (U19) | garde sur la constante (ligne 115) |
| C2 | `RequestQuery` : autre message (« Paramètre illisible. »), constante intacte | **14 échecs** (U19) | corps HTTP différent (ligne 121) : l'assertion sur le corps tient seule, sans la garde |
| C3 | `ApiErrorHandler` : `ValidationException` répondue en 422 | **14 échecs** (U19) | `expected: 400 but was: 422` |
| C4 | `RequestQuery` : l'exception de Tomcat est relancée telle quelle (régression L5) | **14 échecs** (U19) | `expected: 400 but was: 500`, corps « Erreur interne du serveur. » |

Dans chaque mutation, les autres cas de la classe restent verts : les échecs sont ciblés.

## 5. Client `RawHttp`

Vérifié par un banc jetable, hors dépôt : la classe compilée telle quelle face à un faux serveur sur la boucle locale.

| Cas | Résultat |
|---|---|
| Cible avec crochets, pourcentages mal formés, `{ } \| ^` et accent grave | ligne de requête reçue identique octet pour octet |
| Corps plus court que `Content-Length` (fermeture ou réinitialisation) | échec |
| Chunked complet, caractère UTF-8 coupé entre deux blocs | réassemblé correctement |
| Chunked sans dernier bloc, bloc tronqué | échec |
| En-têtes tronqués, réponse vide | échec |
| Serveur muet | échec par `SocketTimeoutException` après 30 s |
| Cible non ASCII | refusée avant envoi |
| Réponse sans `Content-Length` ni chunked, puis fermeture ou réinitialisation | acceptée (voir m1) |

Les 8 refus de Tomcat (crochets et ligne longue) ont été observés avec `Content-Length: 435` et `Connection: close` (affichage temporaire dans le test, retiré ensuite). Une troncature de ces réponses serait donc détectée.

## 6. Points bloquants

Aucun.

## 7. Points mineurs (aucune correction exigée)

Chemins relatifs à `services/board-service/src/test/java/com/taskora/board/`.

- **m1**, `support/RawHttp.java:94` et `:123` : sans `Content-Length` ni chunked, un corps coupé par une réinitialisation est accepté. La Javadoc (ligne 21) promet plus. Sans effet sur les réponses observées. Correction possible : échouer si la lecture finit par une réinitialisation sur une réponse sans cadrage.
- **m2**, `support/RawHttp.java:144` : un chunked arrêté juste après la ligne `0` est accepté sans le CRLF final. Le corps est alors complet.
- **m3**, `security/TomcatQueryDivergenceIT.java:102-107` : le seuil n'est qu'encadré (refus avec `q` de 9 000 octets, service avec 5 000). Une limite déplacée entre ces deux valeurs, en-têtes compris, ne serait pas vue. U22 dit « 7,8 Ko environ » et le seuil dépend de la taille des en-têtes : cet encadrement évite un test fragile.
- **m4**, `security/TomcatQueryDivergenceIT.java:94` : le témoin des crochets encodés ne vérifie que 200 et JSON, pas l'effet du filtre. L'effet des filtres relève d'autres tests, non réexaminés ici.
- **m5**, `security/TomcatQueryDivergenceIT.java:115` : la garde sur la constante double l'assertion de la ligne 121. Sans danger (C2).
- **m6**, `services/pom.xml` (existant) : `includeTestSourceDirectory=false`, Checkstyle ne contrôle pas les tests. Hors périmètre de ce commit.
- **m7**, preuve « aucune écriture » : elle repose sur l'aide existante `assertNoWrites` (`CHECKSUM TABLE` des tables taskora, nombre de lignes de l'outbox). Aucune mutation ne l'a mise à l'épreuve ici. Pour les refus de Tomcat, l'application n'est pas atteinte.
- **m8**, documentation : le §9.4 de la livraison (« aucun test ne fige la divergence ») pourra renvoyer vers `TomcatQueryDivergenceIT` (BackAli ou Paul).

## 8. Intégrité des tests

- `git diff c56ced0..6ec9afa --stat` : deux fichiers **ajoutés** (280 lignes), `security/TomcatQueryDivergenceIT.java` et `support/RawHttp.java`.
- Aucun fichier de `src/main`, aucun `application*.yml`, aucun `pom.xml`, aucun test existant modifié. `INTENTIONAL_DIVERGENCES` intact.
- Aucun `@Disabled` ni hypothèse (`assume`) dans les deux fichiers. Statuts et corps U19 affirmés exactement. Aucun seuil ni exclusion Surefire/Failsafe touché.
- `git diff 6ec9afa..HEAD -- 'services/**/src/test/**'` : vide avant le commit de ce rapport, qui n'ajoute que ce fichier.
- Après les mutations : arbre propre, identique à `6ec9afa`, puis classe ciblée rejouée avec `clean` : 24 verts.

## 9. Hexagonal, sécurité, contrat

Aucun code de production modifié : pas de nouveau contrôle hexagonal ni de nouvelle surface. Le jeton de test est généré à l'exécution, aucun secret dans les deux fichiers. Les comportements figés correspondent à U19 et U22.
