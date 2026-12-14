# Revue de la tranche T1 d'attachment-service, boucle 4

Date : 2026-12-14. Branche `feat/attachment-t1`, HEAD relu `a71276d` (PR 42). Relecteur : BackReviewer.
Périmètre : `f0083e1`, `7729893`, `e706aa4`, `40b01dd`, `161f139`, `f8d55d0`, `e600605`, `d584b93`, `d053632`, `a71276d`.
Références : [boucle 3](2026-12-14-attachment-t1-r3.md), contrat `docs/contracts/openapi/attachment-service.yaml`.

## 1. Verdict : ACCEPTÉ, sous réserve de la CI verte sur `a71276d`

Aucun bloquant, aucun majeur, cinq mineurs. B1, M1 et m1 à m5 de la boucle 3 sont levés.

**Réserve avant fusion** : `attachment-build`, `attachment-sonar` et `attachment-compat` étaient **en cours** pendant la revue. Si l'un d'eux est rouge (test, porte Sonar, miroir), ce verdict tombe.

## 2. Contrôles outillés

Machine sur batterie : ni tests ni Docker en local. Outils statiques hors ligne, JDK 25.

| Contrôle | Commande ou job | Statut | Problèmes |
|---|---|---|---|
| Formatage et style | `./mvnw -o -B -pl attachment-service -Pquality spotless:check checkstyle:check` | OK | 0 (207 fichiers) |
| Nullité et typage | `./mvnw -o -B -pl attachment-service -Pquality clean verify -DskipTests -DskipITs` (116 sources et 91 sources de test recompilées) ; CI `attachment-quality` | OK | 0 |
| OpenRewrite | `./mvnw -o -B -pl attachment-service -Pquality rewrite:dryRun` | OK | aucun changement proposé |
| Tests et couverture | CI `attachment-build (verify)` | **en cours** | non connu |
| Analyse statique | CI `attachment-sonar` (SonarLint : plugin d'IDE, non lancé) | **en cours** | non connu |
| Passes compat | CI `attachment-compat` | **en cours** | non connu |
| Dépendances | CI `attachment-security`, `dependency-check` (poms inchangés) | succès | 0 bloquant |
| Composition | CI `attachment-compose-check` | succès | 0 |

Sans `clean`, la compilation du profil `quality` répond « Nothing to compile » et le Checker ne tourne pas : une preuve locale de nullité exige `clean`.

## 3. Bloquants et majeurs

Aucun.

## 4. Mineurs

- **m1. Branches de `JsonResponseBody` sans test.** `adapter/in/web/JsonResponseBody.java` : table vide (`:30-31`), `Long` (`:49`), valeur nulle ou type refusé (`:50-53`), `\b \f \n \r \t` (`:72-76`), substitut isolé (`:80-81`). Ni `JsonResponseBodyTest` ni le jeu J d'O20 ne les atteignent ; `DEL` n'est pas testé non plus. La classe seule est probablement sous 80 %. La porte Sonar porte sur l'ensemble du nouveau code : une dizaine de lignes ne devrait pas la faire échouer, `attachment-sonar` tranche. Le comportement est correct (§6). Correction attendue (BackTesteur, ajout seul) : ces cas, attendus produits par `json_encode(…, 15)`. La table vide et `Long` n'ont aucun appelant en production.
- **m2. URL présignée possible dans un rapport de test.** `compat/T1MirrorSeed.java:271-272` : `URI.create` cite la chaîne entière, signature comprise, dans son `IllegalArgumentException`, contrairement à la javadoc (« aucun message ne cite l'URL »). Cas limité à une `Location` mal formée, sur une pile jetable. Correction attendue : intercepter et échouer avec le seul libellé du cas.
- **m3. Paramètres « exigés » non exigés.** `compat/T1MirrorSeed.java:278-303` : le contrat exige `response-content-disposition`, `response-content-type`, `X-Amz-Algorithm`, `X-Amz-Expires` et `X-Amz-SignedHeaders`. Le test compare les deux côtés, sans exiger leur présence : une absence des deux côtés passerait. L'ancienne comparaison avait la même limite.
- **m4. Commentaire périmé.** `adapter/in/web/JsonResponseBodyTest.java:22-33` : appel par réflexion « les autres tests compilent sans elle » ; la classe existe désormais.
- **m5. Commits de tests à consigner** (BackAli, AT8 point 8) : `f0083e1` et `40b01dd` modifient des tests existants et ne figurent pas dans l'autorisation transmise à cette revue, qui couvre `e600605` et `d053632`. Leur contenu n'affaiblit rien (§7).

## 5. Points de la boucle 3

| Point | État | Constat |
|---|---|---|
| B1 | **levé** | `ServedUploads.java:24` préfixe `/index.php` pour Symfony en pilote local ; la comparaison est conservée. `traceability.md` consigne la classe verte en CI sur `e706aa4` (run 49270578908, non rejoué par la revue) |
| M1 | **levé** | `attachment-leak-check.sh:34-40` lit tout le flux. Rejoué sur journaux factices : 20 000 signatures, 1 signature et 20 000 crédentiels détectés (`rc=1`), journal masqué accepté (`rc=0`) |
| m1 | **levé** | `attachment-compat.yml:263-266` vérifie `api` et `attachment` |
| m2, m4 | levés | `backend.md` AT9.9 ; `attachment-migration.md:250` et A-ATT-18 |
| m3, m5 | levés | javadoc de `TrelloTransferWriterCompatTest` ; « 70 chemins » dans `T1WebPathCompatTest` |

## 6. Code `d584b93` et `a71276d` : conforme

- **Encodage JSON (`json_encode`, options 15)** : comparaison hors dépôt de `JsonResponseBody.encode` avec `json_encode` (PHP 8.4.13) sur tous les points de code hors substituts, plus un corps à plusieurs clés et la table vide : sorties **identiques octet pour octet** (1 112 066 lignes). Substitut isolé, `Double` et `null` refusés.
- **401** : `Cache-Control: no-cache, private`, `Content-Type: application/json` sans `charset`, `WWW-Authenticate: Bearer`, corps `code` puis `message`. Aucun en-tête applicatif hors contrat.
- **405** : avant l'authentification, sans `Allow`, URL sans chaîne de requête.
- **Hexagonal** : `domain` et `application` inchangés. L'écriture du 401 par `WebErrors.unauthorized` est acceptée : `adapter.in.web.security` dépend d'`adapter.in.web`, et l'ancien import inverse d'`ApiErrorAdvice` disparaît, donc plus de cycle.
- **`PhpJsonEncoder`** : identique à la copie de board (hors paquet et en-tête de copie) ; encore utilisé par `AttachmentJson`.
- **Journaux** : aucune écriture ajoutée. Les messages d'exception de `JsonResponseBody` ne citent que le type de la valeur.

## 7. Intégrité des tests : conforme

Le motif `services/*/src/test`, sans `**`, **ne sélectionne aucun fichier** : son diff vide ne prouve rien. Contrôles faits avec `':(glob)services/*/src/test/**'`.

| Contrôle | Résultat |
|---|---|
| `d053632..HEAD` | vide |
| `e600605..d053632` | `T1MirrorSeed.java` seul |
| `d584b93`, `a71276d` | aucun fichier de test |
| `pom.xml`, `board-service`, `identity-service`, `backend/`, `services/config` sur `e961b76..HEAD` | inchangés |
| `@Disabled`, `assume*`, `Enabled*`, `Disabled*`, `NOSONAR`, `CHECKSTYLE:OFF` | aucun ; `@SuppressWarnings` préexistants (`unchecked`, `resource`) |
| `e706aa4` | huit classes ajoutées, aucune modifiée |
| `40b01dd` | `assume` remplacé par une panne simulée, deux cas déterministes : durcissement |
| `f0083e1` | préfixe `/index.php` et javadoc : correction de B1, assertions inchangées |

`e600605` et `d053632`, ligne à ligne :

| Lot | Changement | Jugement |
|---|---|---|
| T-1, 302 | égalité de chaîne après masquage (`unsigned`, `decode` retirés) remplacée par la règle structurée | alignement. Plus souple sur l'ordre et l'encodage des paramètres, l'identifiant de clé et `X-Amz-Content-Sha256` : les quatre sont prévus par `PresignedLocation`, qui excluait déjà les cinq paramètres avant `f8d55d0`. Hors de ces cinq : mêmes noms et mêmes valeurs, sans doublon ; schéma, autorité et chemin bruts égaux. La portée du crédentiel (région, service, terminaison, format de date) reste vérifiée, au-delà du contrat |
| T-1, 301 | `Location` comparée octet pour octet | durcissement |
| T-1, `Content-Type` | espaces autour de `;` ignorés | alignement sur DV-14 (seul assouplissement, casse toujours exacte) |
| `d053632` | identifiant de clé sorti de la portée comparée, mais exigé non vide | alignement (clés distinctes en CI) |
| T-2 | socket brute à la place de RestAssured | alignement (chemins bruts) ; mêmes assertions, un seul en-tête `Host` envoyé |
| T-3 | guillemets en `"`, `Content-Type` exact, cas avec requête | alignement et durcissement |
| T-4 | `assertLexik401`, `assertJson404` ; `T1Assert` ne met plus en minuscules et n'efface que les espaces autour de `;` | durcissement |
| T-5 | O20, `JsonResponseBodyTest`, cas exigé dans `MirrorScopeTest` | ajouts ; les empreintes `oracleSha256` et `casesSha256` correspondent aux fichiers |
