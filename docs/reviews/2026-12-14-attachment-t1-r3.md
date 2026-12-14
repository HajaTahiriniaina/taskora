# Revue de la tranche T1 d'attachment-service, boucle 3

Date : 2026-12-14. Branche `feat/attachment-t1`, HEAD relu `fb0cd08` (PR 42). Relecteur : BackReviewer.
Périmètre : `85839a3` (AT9, documents), `c7b27fe` (titres), `a2401f5` (tests R3 et R4), `b1003db` (nginx P1), `fb0cd08` (workflow AT9).
Références : [boucle 2](2026-12-14-attachment-t1-r2.md), [recette](2026-12-14-attachment-t1-recette.md), `docs/ci/requests/backend.md` (AT9).

## 1. Verdict : REFUSÉ

Un bloquant (un test compat qui échoue par construction en pilote local) et un majeur (le contrôle de fuite peut laisser passer une fuite détectée). Le reste est conforme.

## 2. Contrôles outillés

Machine sur batterie : ni `verify`, ni Docker en local. La CI de la PR 42 (run `49268109281`, sha `fb0cd08`) fait foi ; l'état ci-dessous est celui relevé pendant la revue.

| Contrôle | Commande ou job | Statut | Problèmes |
|---|---|---|---|
| Formatage et style | local, hors ligne : `./mvnw -o -pl attachment-service -Pquality spotless:check checkstyle:check` (JDK 25) | OK | 0 |
| Nullité, typage, OpenRewrite | CI `attachment-quality` | succès | 0 |
| Tests et couverture | CI `attachment-build` (garde AT9.5 comprise) | **en cours** | non connu |
| Passes compat | CI `attachment-compat` | **en cours** (pile au démarrage) | non connu |
| Composition | CI `attachment-compose-check` | succès | 0 |
| Analyse statique | CI `attachment-sonar` (SonarLint : plugin d'IDE, non lancé) | **en cours** | non connu |
| Dépendances | CI `attachment-security` (OWASP Dependency-Check) | succès | condition C1 de la boucle 2 **levée** |
| Pages de référence, oracle `backend/` | `diff`, `cmp`, `sha256` rejoués en local | OK | 0 écart (oracle `vendor/` : CI) |
| Syntaxe des scripts | `bash -n` sur les quatre scripts | OK | `shellcheck` non installé |

## 3. Bloquant

### B1. `TrelloTransferWriterCompatTest#transferredRowIsRead` échoue en pilote local

- Fichiers : `services/attachment-service/src/test/java/com/taskora/attachment/compat/TrelloTransferWriterCompatTest.java:140` et `.../compat/ServedUploads.java:20-24`.
- `ServedUploads.disposition(SYMFONY, clé)` appelle `http://api:80/uploads/<clé>`. En pilote local, FrankenPHP sert lui-même le fichier, sans `Content-Disposition` (contrat `attachment-service.yaml:83`, DV-10 ; c'est pourquoi `T1MirrorSeed.java:179` préfixe `/index.php`). La valeur attendue est donc `null`, et `isEqualTo` échoue contre le `inline; …` d'attachment-service.
- Effet : la passe L1 « T1 local : miroir et écrivains croisés » d'`attachment-compat` est rouge ; SC-ATTACH-038 n'est pas prouvé en local. La passe S3 n'est pas touchée.
- Constat par lecture ; la CI n'avait pas encore atteint L1.
- Correction attendue (BackTesteur, avec l'autorisation de Paul) : en pilote local, lire la référence Symfony sur `/index.php/uploads/<clé>`, comme `T1MirrorSeed#symfonyPath`. Ne pas retirer la comparaison avec Symfony.

## 4. Majeur

### M1. Contrôle de fuite : `pipefail` avec `grep -q` peut masquer une fuite

- Fichier : `docker/compat-runner/attachment-leak-check.sh:33` et `:37` (avec `set -euo pipefail`, `:10`).
- `if grep -ohE … | grep -vqxF …` : le second `grep` sort à la première valeur en clair, le premier reçoit `SIGPIPE`, le pipeline rend 141 et le `if` est faux. La fuite n'est pas signalée et les journaux restent publiables.
- Reproduit par la revue : 20 000 lignes `X-Amz-Signature=<valeur>` donnent « non détecté » (`rc=141 0`) ; une ligne seule est détectée. L'ancienne étape du workflow n'activait pas `pipefail`.
- Correction attendue (Manuel) : lire tout le flux avant de décider, par exemple `bad="$(grep -ohE … | grep -vxF … || true)"` puis `[ -n "$bad" ]`.

## 5. Mineurs

- m1 : `.github/workflows/attachment-compat.yml:262-264` : après la bascule locale, seul `AWS_S3_PUBLIC_URL` d'`attachment` est vérifié vide ; AT9.6 point 4 vise aussi `api`.
- m2 : `docker/compat-runner/attachment-stack.sh:75` : la sonde de `wait-web` utilise `/uploads/absent.pdf` au lieu de la clé valide d'AT9 P7. Le choix est justifié (une clé valide absente est redirigée en S3) ; mettre AT9 à jour.
- m3 : `TrelloTransferWriterCompatTest.java:28` : « aucun auteur » n'est pas une propriété de `TrelloFileTransfer::attach`, qui reprend `$file->getUploader()` (nul possible). Sans effet sur la diffusion ; corriger la javadoc avec B1.
- m4 : `docs/architecture/attachment-migration.md:250` : la ligne T1 ne dit pas que seules `GET` et `HEAD` de `/content` suivent l'amont.
- m5 : `T1WebPathCompatTest.java:17` annonce 73 chemins ; le corpus en donne 70 sous `/uploads/` (minimum de la garde correct).

## 6. Contrôles manuels

**Qualité des nouveaux tests (hors B1) : conforme.**
- SC-ATTACH-039 : `JdbcUserDirectoryIT` exécute `findById`, `findByEmail` et `findByIdMatching` sur MariaDB sous le compte `attachment` (requête unique et paramétrée, collation, `password` interdit). `IdentityTokenContentIT` couvre membre, `uid` et `username` divergents (401, aucune lecture du stockage), `uid` inconnu, non-membre. `IdentityTokenCompatTest` prend un jeton réellement émis par identity-service et compare Symfony et attachment en `GET` et `HEAD`.
- SC-ATTACH-038 : `BoardCommentWriterCompatTest` écrit par board-service et vérifie l'état avant et après (renommage, suppression) ; `TrelloTransferWriterCompatTest` écrit la ligne en SQL sans appel à Trello et nettoie en `finally`.
- Assertions exactes, préfixe `att-compat-`, secrets aléatoires ou factices, aucun secret versionné.

**nginx P1 (`b1003db`) : conforme.** Le `map` envoie `GET` et `HEAD` à `$upstream_attachment_t1`, le reste à `api:80`. Seul l'emplacement `/content` change. La variable ne commence pas par `upstream_`, comme l'exige `NginxClaimListenerStaticTest`.

**Workflow AT9 (`fb0cd08`) : conforme hors M1, m1 et m2.** Passes S1 à S8, mode 301 et L1 à L8 présentes ; bascules par `taskora-upstream set` sans recréer `web`, retour par `trap` EXIT vérifié par `show` ; rapports suffixés avec minimums (37, 70, 3, 2) et contrôle de fraîcheur ; garde de `verify` conforme à AT9.5 ; journaux capturés avant chaque recréation et publiés seulement s'ils sont propres ; aucun secret affiché par les scripts.

**Hexagonal et sécurité :** aucun fichier de `services/**/src/main` modifié dans le périmètre.

## 7. Intégrité des tests : conforme

| Contrôle | Résultat |
|---|---|
| `git diff -w c7b27fe^ c7b27fe` | 15 lignes, chaînes de `@DisplayName` seulement, conformes au tableau des écarts de la recette §2 et à m9 |
| `git diff --diff-filter=M --name-only a2401f5^ a2401f5` | vide (six ajouts) |
| `git log 8b30973..HEAD -- services/attachment-service` | `c7b27fe`, `a2401f5` seulement |
| Tests de board modifiés depuis `8b30973` | venus du merge d'origin/main (`e572b1e`) ; `git diff e572b1e HEAD` sur board, identity, `backend/`, `services/config` est vide |
| `services/pom.xml`, `services/attachment-service/pom.xml` | inchangés (seuils, exclusions, tags) |
| `@Disabled`, `assume*`, `EnabledIf`, `DisabledIf`, `NOSONAR`, `CHECKSTYLE:OFF` | aucun (le `skipTests` du `Dockerfile` est la construction de l'image) |

## 8. Pour lever le refus

1. Corriger B1 et M1.
2. `attachment-compat`, `attachment-build` et `attachment-sonar` verts sur le nouveau sha ; les passes `local`, `bascule*` et `s3-301` doivent apparaître dans le résumé du job.
