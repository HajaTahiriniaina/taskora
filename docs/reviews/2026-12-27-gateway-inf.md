# Revue — gateway G1, reprise R1, lot INF et validations (BackReviewer, 27/12/2026)

PR #103 (brouillon), `feat/gateway-inf`, `2c472b6`. Périmètre : `git diff 30e0049...HEAD`.

## 1. Verdict : REFUSÉ

La CI de la tête est rouge sur deux jobs (run 52114670148), donc `ci-gate` ne peut pas passer (§9).

## 2. Outils

| Contrôle | Statut |
|---|---|
| Local, JDK 25 : `spotless:check checkstyle:check clean verify` (`security-jwt,gateway`) | succès ; 67 et 556 tests, 0 échec, 0 ignoré |
| Local : `-Pquality clean compile test-compile` ; `rewrite:dryRun` | succès, 0 avertissement ; aucun changement |
| CI : `gateway-build`, `gateway-quality`, `gateway-sonar`, `gateway-image`, `gateway-compose-check` | succès (run 52114670148) |
| CI : `gateway-security` (Dependency-Check), `gateway-trivy` | succès |
| CI : compat et contrôles compose d'identity, board, attachment, notification, import | succès |
| CI : `gateway-compat` | **échec** (B1) |
| CI : `gateway-nginx-routing` | **échec** (B2) |
| `gateway-e2e` (52114669901), `gateway-measures` (52114669902) | succès, hors `ci-gate` |

## 3. Bloquants

### B1 — Le miroir a six écarts non nommés (SC-GW-002, SC-GW-029)
Passes A, D et routage B verts ; `b` et `b-perimetre` rouges. Trois causes :

| Cas | Scénario d'échec | Cause, fichier | Correction attendue |
|---|---|---|---|
| 106, 107, 124, 127 (401) | sans gateway : `X-Content-Type-Options: nosniff` ; avec : en-tête absent | produit : `services/security-jwt/src/main/java/com/taskora/security/jwt/LexikErrorResponse.java:58` | BackCodeur : poser l'en-tête sur le 401 de la gateway, sans le doubler dans les services qui partagent le module |
| 30 (`/cards?lists=…`) | corps identiques à l'identifiant de liste près, utilisé comme clé d'objet (`"1"` / `"5"`) | test : `compat/MirrorNormalizer.java:51` ne masque pas ces clés | BackTesteur, sans masquer d'autre champ |
| 119 (`GET /api/cards/[1]`) | 400 des deux côtés ; page HTML du service sans gateway, corps et `Content-Type` absents avec | écart hors GD-1 à GD-4 (`compat/MirrorCorpus.java:405`) ; la gateway refuse probablement elle-même `[` (non vérifié) | BackAli et Paul : nommer l'écart (GD-3 étendu) ou aligner |

### B2 — SC-GW-020 rouge : pas de 502 en 30 s, gateway retirée
`frontend/docker/tests/nginx-routing-gateway.sh:386` : `GET /api/boards/1/lists` → `000` au lieu de 502, 31 s après le retrait du conteneur.
Cause probable, non prouvée : après expiration du cache DNS (10 s), la résolution de `gateway` reste sans réponse jusqu'au `resolver_timeout` de nginx (30 s par défaut, `frontend/nginx.conf:52`), égal au `--max-time 30` du test. Le même `nginx.conf` passait sur `57d217b` : intermittent.
En production, toute l'API pendrait 30 s au lieu d'un 502 immédiat.
Correction attendue : confirmer la cause, puis borner `resolver_timeout` (avis BackAli, l'effet touche aussi `legacy`). Ne pas allonger le délai du test. Les cas suivants du script (SC-GW-020 bloquée, 20 commutations, requête longue, `nginx -t`) n'ont **pas tourné** sur la tête.

## 4. Majeurs

- **M1, SC-GW-012 partiel** (`.github/workflows/gateway-e2e.yml:570-579`). Le navigateur passe par la gateway pour identity, board C1/C5, attachment T1 et notification T1. Jamais avec attachment T2 à T4, notification T2 et T3 ni import sur leur service, soit l'état attendu à la mise en service. Une régression propre à ces routes resterait verte. La demande GG1-6 est respectée ; le critère « e2e complète » (§2) ne l'est pas. À traiter avant la mise en service.

## 5. Mineurs

1. `frontend/nginx.conf:391` : en `legacy`, `api` n'est plus résolu au démarrage mais à la requête. Seul écart de comportement avec `main` relevé. `api` absent : `web` démarre et `/api/` répond 502 (peut-être après 30 s, voir B2) au lieu d'un refus de démarrage.
2. `config/InterruptedExchangeTurboFilter.java:66` : sur `Operators`, une remise à zéro venue d'un **amont** et abandonnée par Reactor est aussi écartée, sans aucune ligne.
3. `frontend/docker/taskora-upstream:303` et suite : aucune restauration (`nginx -t` en échec, relève non confirmée) n'est exercée par un test.
4. `.github/workflows/gateway-compat.yml:123` : commentaire périmé (la preuve d'identity se fait en base depuis `c2018d9`).
5. `gateway-e2e` : la preuve demande une requête par famille ; pour board, les sondes du script suffisent à l'obtenir.
6. SC-GW-022 : pic de la gateway à 53 % ; 384 Mio conseillés, compose reste à 512 Mio et G-ADR-15 ne porte pas la mesure (requis avant mise en service, §9). Relevé au passage : `attachment` atteint 1 092 763 648 octets pour une limite de 1 073 741 824, sans OOM (hors G1).
7. `verify` : « Surefire is going to kill self fork JVM » persiste.
8. `InterruptedExchangesLogTest.repeatedAbortsStayQuiet` a échoué en CI sur `57d217b`, vert sur la tête après `526a646` ; un seul passage, stabilité non établie.

## 6. Contrôles sans constat

- **Dormance** : clé `legacy`, profil `gateway` non activé, E9 `off`, `web` sans dépendance. `map` exactes pour les 15 emplacements, limites, délais, en-têtes inchangés ; 8088 et `/uploads/` intactes ; aucun `/index.php` ; `/internal/**` normalisé reste 404 ou refusé. Réserve : mineur 1.
- **taskora-upstream** (lecture ; migration verte en CI avant la tête, job arrêté avant ce pas sur la tête) : santé avant toute écriture, listes fermées, restauration codée.
- **Gateway** (lecture et tests) : pipeline sans blocage ni accumulation ajoutée par la garde, requête fautive jamais terminée vers l'amont ; en-têtes ; libellé `#commun` ; options JVM.
- **Workflows** : actions épinglées, `permissions` minimales, secrets éphémères masqués, projets jetables.
- **Mesures** : SC-GW-022 et 023 dans les seuils sur la tête.

## 7. Intégrité des tests : conforme

- Aucun commit de code ne touche un test. Aucun `@Disabled`, seuil ni exclusion.
- Tests existants modifiés : `NginxClaimListenerStaticTest` et cas (a) de la migration, conformes au §6 (ajouts en plus).
- `5657276` : ajouts seuls, avant le correctif `57d217b`. Accepté.
- `a997e6e` : style seul, mêmes délais et assertions. Accepté.
- `8b3f090`, `058b87b` : validations nouvelles (R3), après le code, rien d'existant modifié. Accepté.
- `c2018d9` : deux attendus corrigés (`/api/health` jeton invalide 401 ; `trello-files` 404, T2 absente d'import-service) et preuve d'identity plus forte. Accepté. Conséquence : le miroir ne compare aucune réponse réelle d'import T2.

## 8. Non vérifié

- `frontend-e2e-board` et `ci-gate` du run 52114670148 : en cours à la rédaction.
- Fin de `nginx-routing-gateway.sh`, migration et journal public sur la tête (job arrêté par B2).
- Aucun conteneur, image ni pile lancés ici : nginx, `taskora-upstream` et compose jugés sur lecture et CI.
- SC-GW-010 en répétition (RB0 à RB9), SC-GW-027, volet « service recréé » de SC-GW-021.

## Contre-revue (27/12/2026, `2c472b6..7e86a0f`)

### Verdict : REFUSÉ pour fusion en l'état (un seul rouge produit : SC-GW-020)
Les corrections de code sont acceptées. `gateway-nginx-routing`, requis par `ci-gate`, reste rouge en attente de P-G1-7.

### Contrôles
- Local, JDK 25, ciblé : `spotless:check checkstyle:check verify` avec `-Dtest=...` (crochets, nosniff, clés de liste, journaux, routes publiques et internes, architecture), `-Djacoco.skip` : 156 tests, 0 échec, 0 ignoré. Couverture, `-Pquality`, `rewrite:dryRun` non relancés ici.
- CI, run 52119741625 (`41634fc`) : build, qualité, Sonar, image, Dependency-Check, Trivy et `gateway-compat` verts ; `gateway-nginx-routing` et `board-compat` rouges ; `import-memory` et `frontend-e2e-board` annulés (non vérifiés).
- Tête `7e86a0f`, run 52122292577 : non vérifié (seul `changes` fini), de même que `gateway-e2e` et `gateway-measures` de la tête. Depuis `41634fc` : retrait de `resolver_timeout` et documentation seulement.

### B1 : levé
- Corpus entier comparé : artefact du run, 135 cas de référence, passes A, B, D jouées, `unnamed-gaps.txt` vide, écarts observés tous nommés (GD-1, GD-3, GD-4). Les cas 30 et 119 sont identiques.
- Cas 12 : le miroir n'est pas aveugle. `/api/health` est une route publique (`PublicRoutes`), la gateway relaie le jeton invalide et Symfony répond lui-même son 401, sans nosniff, dans les deux passes. La gateway n'y ajoute rien ; l'affirmation contraire est fausse pour ce cas. `X-Content-Type-Options` fait bien partie des en-têtes comparés.
- Crochets : les filtres jugent la forme échappée, qui se décode comme l'originale ; `Restore` ne remet la forme brute que si la cible sortante en est l'échappement exact. Aucun contournement trouvé (jeton, routes interdites, famille). Mineur : aucun test ne combine crochets et route interdite ou préfixe public.
- Clés de liste : seule la forme `"<n>":{"items":[` est masquée, avec témoins.

### B2 : cause établie, correction en attente (P-G1-7)
- Mesure sur `41634fc` : juste après `stop` ou `rm`, les requêtes des workers à l'adresse en cache n'ont pas de réponse en 10 s ; après 11 s, 502 en 11 ms au plus. Mon hypothèse `resolver_timeout` est écartée. Le reste du script a tourné et passé (`nginx -t` en échec, gateway bloquée, 20 commutations, requête longue).
- P-G1-7 est fondée : les 15 emplacements `/api/` n'ont pas de `proxy_connect_timeout`. À dire à Paul : (a) la borne de 10 s vient du test, SC-GW-020 ne demande que « 502 » ; (b) ce que reçoit finalement le client dans cette fenêtre, et après combien de temps, n'est pas mesuré (défaut nginx : 60 s) ; (c) « même délai pour tout service arrêté » est déduit, non mesuré ; (d) `/uploads/` n'est pas couvert par la proposition.

### `board-compat` : préexistant, intermittent
`T2MirrorCompatibilityTest.archiveAndTrashWrites:406` : Symfony rend [3, 5], board [5, 3]. Tri `deleted_at DESC` à la seconde (`JdbcArchiveTrashReadModel.java:117`, départage `c.id` ; aucun départage côté `TrashController.php:36`) : le résultat dépend du passage d'une seconde entre les deux suppressions. La PR ne touche ni ce test, ni le code de board, ni `backend/`. À confier à BackTesteur ; une relance du job suffit sans garantie.

### M1 : partiellement traité
La configuration `services` est verte sur `41634fc` (32 tests passés, 0 ignoré). Sa preuve ne porte que sur `ATTACHMENT_T1`, `ATTACHMENT_T2`, `NOTIFICATION_T1`. Board y est commuté mais sans preuve par famille (la configuration `board C1, C5` couvre board seul). `ATTACHMENT_T3`, `NOTIFICATION_T2`, `IMPORT_T1` et `IMPORT_T2` (laissé sur `api:80`) n'ont aucun parcours : à couvrir en répétition.

### P-G1-8 : question incomplète (mineur)
Le 401 d'attachment est bien sans nosniff (`SecurityConfig.java:50,84`). Mais celui de Symfony aussi (cas 12) : pour toute route protégée encore servie par `api:80` (tranche en `legacy`, `IMPORT_T2`, route inconnue), la gateway ajoute l'en-tête. GD-5 doit le dire. Le miroir ne le voit pas, ses 401 protégés venant de services qui posent déjà nosniff.

### Mineurs de la revue
Traités : 2 (limite documentée, trace DEBUG), 4, 3 pour `nginx -t` (la relève non confirmée reste sans test). Partiel : 6 (mesure inscrite dans G-ADR-15, `mem_limit` reste à 512 Mio). Restants : 1, 5, 7. 8 : build vert sur `41634fc`, stabilité toujours non établie.

### Intégrité des tests : conforme
`da5324a` et `a6027fe` précèdent le code. `e6d8ce9`, `745807d`, `2c598eb` ne touchent aucun test. Script nginx durci (30 s à 10 s, arrêt et suppression) ; aucun `@Disabled`, seuil ni exclusion.

### Avant la mise en service
Décision P-G1-7 et SC-GW-020 vert ; CI de la tête verte ; GD-5 nommé ; répétition RB0 à RB9 (SC-GW-010), avec les parcours sans e2e et la valeur de `mem_limit` ; SC-GW-027 ; volet « service recréé » de SC-GW-021.

## Contre-revue finale (27/12/2026, `7e86a0f..7fc1644`)

### Verdict : ACCEPTÉ pour fusion, sous réserve que `ci-gate` soit vert
Périmètre : `0029a2d..7fc1644` hors import T2. La fusion `db4c547` a le même arbre que la fusion automatique de `0029a2d` et `f101a82` (`git merge-tree`) : rien de perdu ni d'altéré.

### Bloquants
Aucun. B2 est levé : SC-GW-020 est vert.

### Majeur (avant de déployer `web` en production, ne bloque pas la fusion)
- **Retour arrière : deux consignes contraires** (`frontend/docker/taskora-upstream:50-51` contre `docs/specs/phase-7-gateway-workorder-g1.md:245`). L'ancienne image refuse le fichier repris et `web` ne démarre pas (rejoué ici). L'en-tête du script dit « reprise par `init --from-env` » ; §8.4 dit « jamais » : les amonts reviennent alors aux valeurs de l'environnement, à `api:80` pour celles qu'il n'a pas. §8.4 ne donne pas de commande, et `exec` n'est plus possible une fois l'ancienne image en échec. Attendu : en-tête corrigé, et dans le plan de déploiement de `web` une copie du fichier avant, puis le retrait des quatre lignes (`upstream_import_t1`, `upstream_import_t2`, `upstream_api_gateway`, `gateway_login_limit`), nouvelle image encore en service ou par `run --rm --no-deps --entrypoint sed web`.

### Mineurs
1. `frontend/nginx.conf:379` : changement en production absent de R5. Un export Trello de plus de 21 Mio reçoit un 413 HTML de nginx au lieu du 400 JSON de Symfony (`backend/src/Controller/ImportController.php:37`) ; le front affiche alors « Une erreur est survenue. » (`frontend/src/app/core/auth.interceptor.ts:24`).
2. `frontend/nginx.conf:411` : `proxy_redirect http://api:80/ /` reproduit la réécriture d'avant (lecture de la configuration) ; aucun test ne l'exerce.
3. `services/gateway/src/test/java/com/taskora/gateway/compat/GatewayMirrorScopeTest.java:118-121` : GD-5 n'a de cas que pour attachment, et ce test interdit un cas Symfony, que SC-GW-029 nomme pourtant.

### Production sans gateway
- **Reprise du fichier, rejouée sans conteneur** (script de `a2b018a` puis de HEAD, `flock` et `nginx` simulés, environnement hostile) : les 17 lignes d'origine sont identiques à l'octet, quatre lignes ajoutées (`api:80`, `api:80`, `legacy`, `off`), second démarrage sans changement. L'ancienne image refuse le fichier repris et le laisse intact.
- **Lecteurs de l'interrupteur de purge** (`TrashPurgeSwitch.php`, `FileTrashPurgeSwitch.java`) : inchangés ; une seule ligne `trash_purge_owner`, les lignes ajoutées ne la citent pas.
- **nginx** (lecture et CI) : `api` résolu à la requête comme les amonts déjà en variable ; URI et en-têtes inchangés ; aucun `depends_on` ni nom nouveau requis au démarrage ; 5 s bornent la seule connexion ; `set` n'attend pas une requête longue. Aucun fichier de `frontend/src` ne change.
- **Précaution de déploiement** : `web` dépend d'`api` et la configuration compose d'`api` et de `database` a changé depuis `a2b018a`. Recréer avec `--no-deps web`, sinon compose peut recréer la base. L'état compose réel de la production est non vérifié.
- Le journal public gagne `rt=` en fin de ligne ; les motifs `" 5xx "` des scripts d'exploitation restent valables.

### CI de `7fc1644`
- `gateway-nginx-routing` (job 161210055424) vert. SC-GW-020, la plus longue des 20 requêtes : arrêt 5,011 s puis 0,008 s ; suppression 5,009 s puis 0,013 s ; après redémarrage de `web` 0,011 s ; gateway bloquée conforme ; 320 requêtes après 20 commutations, aucune sur l'ancien amont.
- R5-a : 502 en 0,001 s sans `api`, servi dès son apparition. R5-b : `api` recréé retrouvé en 10 s (15 au plus). R5-c : `api` 5,008 s puis 0,007 s ; `board` 5,006 s puis 0,005 s. R5-d : réponse à 8 s et corps en 7 s servis. R5-e : joué, `set` et rafale en 0 s.
- Migration (a) à (p) réussie, (o) et (p) joués ; SC-GW-014, 015, 016 verts.
- `gateway-compat` (job 161210055341) vert : `unnamed-gaps.txt` vide, 13 écarts observés, tous GD-1, GD-3, GD-4 ou GD-5 ; `trello-files` servi par import dans le corpus.
- `gateway-e2e` (52133986998, cinq configurations) et `gateway-measures` (52133986984) verts.

### Contrôles locaux (JDK 25, ciblés)
`spotless:check`, `checkstyle:check` ; gateway `verify -Djacoco.skip` : 600 tests, 0 échec, 0 ignoré ; `NginxClaimListenerStaticTest` : 22 tests, 0 échec. « Surefire is going to kill self fork JVM » persiste.

### Intégrité des tests : conforme
- `a1e3786`, `1a44569`, `a6cbf61`, `dc16df1` précèdent `14622af` ; `14622af`, `b6933b7`, `7fc1644` ne touchent aucun test ; aucun `@Disabled`, seuil ni exclusion.
- `all_502` : 504 admis seulement tant que l'adresse est en cache (P-G1-7). La borne reste 10 s (`curl` passe à 15 s pour mesurer) et la page nginx est vérifiée plus strictement.
- GD-5 (P-G1-8) : même 401 et même corps, `nosniff` en plus, rien d'autre. La tolérance du marqueur est limitée à `X-Taskora-Backend: attachment` retiré côté référence, dans GD-5 seul, avec témoins ; marqueur éteint en exploitation. Elle ne masque rien.
- Attendus `trello-files` (404 devenu 200, 400, 200, 200) : conséquence de la fusion d'import T2 ; la comparaison porte désormais sur de vraies réponses.

### Non vérifié
- `ci` (52133987186) non fini à la rédaction : `import-build`, `gateway-sonar`, `frontend-test-report`, puis `ci-gate`. Tous les jobs alors finis étaient verts.
- Tests de référence rouges avant le code (lecture de l'historique seulement). Couverture, `-Pquality`, `rewrite:dryRun`, Sonar et dépendances non relancés ici ; valeurs de SC-GW-022 et 023 non relues.
- Image `web` réelle, DNS et compose de la production ; SC-GW-010 en répétition, SC-GW-027. M1 (parcours e2e incomplets) reste à traiter avant la mise en service de la gateway.

## Complément (27/12/2026, `0e0f68c..7c0182d`)
Verdict : ACCEPTÉ pour fusion, sous réserve que `ci-gate` soit vert sur `7c0182d` (non poussé à la relecture, aucune CI sur ce commit).
Majeur : levé. `taskora-upstream` : commentaires seuls ; commande `sed` du §8.4 rejouée sans conteneur sur le fichier repris depuis `a2b018a` (identique à l'octet, ancienne image redémarrée, `show` inchangé ; variante avec import aussi) ; `run --entrypoint sh` ne dépend pas du démarrage de `web`. `sed` de BusyBox non rejoué.
Mineurs de la contre-revue finale : 1 traité (R5) ; 2 et 3 restent.
Tubes vers `grep -q` : aucune exigence affaiblie (lecture en échec = rouge). SIGPIPE plausible : run 52138969980, `set` répond « aucun changement » (valeur déjà `gateway:8080`) juste avant « non effectif ».
Nouveau mineur : `docs/specs/phase-7-gateway-workorder-g1.md:348` recrée avec `--no-build` sans dire de construire l'image avant ni de garder l'ancienne pour le retour (`web` n'a pas de tag `image:`).
