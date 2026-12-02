# Revue BackReviewer : lot B (N1), e-mails dans les journaux `prod` de Symfony (02/12/2026)

Périmètre : `fe15fd5..9d469ef` (branche `feat/board-m2-n1-tests-lot-b`), boucle n° 1.
Référentiel : [exit-paul §2](2026-12-01-board-t1-exit-paul.md) (N1), SC-BOARD-026 étendu à `api`.

| Commit | Auteur (rôle) | Objet |
|---|---|---|
| `f52a140` | BackTesteur | `ProdLogsHaveNoEmailTest` (4 tests) et `tests/Support/prod_kernel_runner.php` |
| `9d469ef` | BackCodeur | `backend/config/packages/monolog.yaml` (`when@prod` seulement) |

## 1. Verdict

**ACCEPTÉ**, sans point bloquant. Les quatre exigences de Paul sont tenues et prouvées :
- test écrit d'abord et rouge sur le code d'avant (3 échecs sur 4) ;
- 0 e-mail en `prod` pour 400, 403, 409, 500 et les 401 ;
- une 500 vide toujours le tampon ;
- gestionnaire `security` dédié, niveau `warning`.

Suite complète verte, 174/174. Cinq points mineurs (§4). Un seul mérite décision de BackAli avant T2 : m1 (les nouveaux `excluded_http_codes` sont plus larges que nécessaire, et font perdre du diagnostic).

## 2. Contrôles outillés
PHPUnit rejoué comme `backend.yml` dans la pile jetable `-p taskora-n1-review` :
- env-file vide ;
- secrets `openssl rand -hex 32` éphémères, jamais affichés ;
- `unset` des 3 `INTERNAL_*` ;
- ports 127.0.0.1 : `DB_PORT=3398`, `API_PORT=8099`, `WEB_PORT=8197`. Le 8100 proposé était pris par `scoplan-agent`, j'ai pris 8197 après vérification ;
- aucun `.env` lu ;
- `down -v --rmi local` exécuté, puis `docker rmi` de l'image `taskora-n1-review-api` que `--rmi local` laisse (nom explicite) ;
- contrôle final : 0 conteneur, 0 volume et 0 image `n1-review` ; les 4 conteneurs `taskora-*` d'exploitation n'ont pas bougé.

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Test du lot, code corrigé (`9d469ef`) | `phpunit --filter ProdLogsHaveNoEmailTest` | OK | 4/4, 73 assertions |
| Suite complète | `phpunit --log-junit …` (comme la CI) | OK | **174/174**, 688 assertions, 4 min 35 |
| **Preuve rouge** : même test sur le code d'avant (`f52a140`, extrait par `git archive` dans le scratchpad, worktree inchangée) | idem | FAILURES | **3 échecs sur 4** (voir ci-dessous) |
| Configuration prod complète | `debug:config monolog --env=prod` (archive de `HEAD`) | conforme | gestionnaire `security` présent (voir §3.3) |
| Variante « seulement `!security` » | test du lot sur copie avec `excluded_http_codes: [404, 405]` | OK | 4/4 : les nouveaux codes exclus ne sont pas nécessaires au test (m1) |
| Formatage, style, Checker, OpenRewrite, Sonar, Dependency-Check | | sans objet | Lot PHP (YAML et tests PHP). Aucun outil de ce type n'est configuré côté `backend/` (pas de php-cs-fixer, PHPStan ni composer audit en CI). C'est un manque d'infrastructure connu, déjà signalé aux lots précédents, pas propre à ce lot. |

Détail de la preuve rouge sur `f52a140` :
- test 1 (400, 403, 409) : **3** occurrences d'un e-mail distinctif ;
- test 2 (500) : **1** occurrence ;
- test 3 (sonde `security`) : le WARNING n'est pas journalisé hors tampon ;
- test 4 (401) : **vert aussi avant le correctif**. Il est donc un garde-fou de non-régression et non une preuve du défaut (m3).

## 3. Contrôles manuels

### 3.1 Fidélité à la configuration `prod` (verdict : fidèle)
Le runner sous-classe le noyau (`N1ProdKernel extends App\Kernel`, `prod`, `debug=false`). Il ne change que trois choses :
- `getCacheDir()` et `getBuildDir()` pointent vers un répertoire temporaire ;
- une passe de compilation `TYPE_BEFORE_REMOVING` ajoute un alias public `n1.security_logger` vers `monolog.logger.security`, uniquement si ce service existe.

Aucune de ces trois modifications ne touche à l'extension monolog, aux handlers, aux canaux, ni à `framework` ou `security`. La config chargée est celle de `when@prod`, et `when@test` n'est jamais lue (`APP_ENV=prod`). Rien dans `src/` ne dépend de `N1_*` : aucun code de production conditionné aux tests. Un défaut : la sonde ne prouve que la création du handler, pas ce que loggue `security` en réel (m2).

### 3.2 Robustesse et hygiène des tests
- **Un sous-processus par requête** : le tampon `fingers_crossed` est celui de la production (une requête, un tampon).
- **Sortie sans fuite** : les assertions comptent les occurrences et n'affichent jamais l'e-mail. Les e-mails sont `n1-<hex aléatoire>@example.test`.
- **Secrets** : `APP_SECRET` aléatoire par processus, jamais écrit. `DATABASE_URL` n'est passée que par l'environnement du fils, pas par argv. Les identifiants S3 factices visent le port fermé 127.0.0.1:1. Aucun secret en clair dans les tests.
- **Nettoyage** : `tearDown` supprime le cache ; les fichiers `n1-out-` et `n1-err-` sont supprimés après `proc_close`. Résidu possible en cas d'échec de `proc_open` (m5).
- **Base** : refus de tout autre nom que `*_test`.
- **Regex e-mail** : `[A-Za-z0-9._%+-]+@…\.[A-Za-z]{2,}` est large et sans faux négatif sur les e-mails du projet. Limites : pas de contrôle de la forme `%40` ni des charges JWT en base64 (m2).
- **Dépendance de la 500 à `S3FileStorage`** : la 500 vient d'une pièce jointe lue via un stockage S3 injoignable. Elle ne conditionne aucun code de production et échoue bruyamment (`assertSame(500, …)`) si la route change. Fragilité : elle ne tient que tant que `GET /api/attachments/{id}/content` passe par le stockage sans capter l'exception (m4).

### 3.3 Correctif `monolog.yaml`
- **Minimal** : 10 lignes ajoutées, 2 modifiées, uniquement sous `when@prod`. `when@dev` et `when@test` sont intacts (diff vide hors du bloc `prod`).
- **Pas de doublon** : `main` exclut `security` (`channels: ["!deprecation", "!security"]`, résolu en `exclusive`) ; le gestionnaire `security` ne prend que ce canal (`inclusive`) à `warning`. Une ligne `security` n'est donc écrite qu'une fois : par `security` seulement, jamais par `main`.
- **`debug:config monolog --env=prod`** : `main` (fingers_crossed, error, `nested`, `exclusive [deprecation, security]`, buffer 50, 7 codes exclus), `nested` (stderr, JSON), **`security`** (stream, stderr, `warning`, `inclusive [security]`, JSON), `console`, `deprecation`. Conforme.
- **Gestionnaire `security` sans identifiant** : il reçoit tout événement du canal au niveau `warning`, et le test (e-mails distinctifs, regex) n'a vu aucune adresse.
- **Journal d'accès nginx (point 3 de Paul)** : l'écoute 80 n'a pas d'`access_log` propre (seule l'écoute 8088 déclare `claim_internal`, `nginx.conf:227`). C'est donc le journal par défaut de l'image officielle (stdout, statut inclus). 401 et 403 restent visibles ; vérification statique, pas de rejeu de nginx dans ce lot.
- **Effet des nouveaux `excluded_http_codes` (400, 401, 403, 409, 422)** :
  - Perte : une exception 4xx n'est plus journalisée du tout (ni la ligne ERROR, ni le tampon : routes, doctrine, etc.). Sans l'exclusion, Symfony journalise les `HttpException` < 500 à `error` : elles étaient donc journalisées avec leur contexte.
  - Ce qui reste : le statut dans nginx, et la réponse JSON au client. Pour 400, 409, 422 l'information utile (message métier) est dans la réponse, mais plus côté serveur.
  - **L'exclusion de 400, 409 et 422 n'est pas nécessaire au but du lot** : une variante avec `excluded_http_codes: [404, 405]` et `!security` passe 4/4 et 73 assertions. Retirer `security` du tampon suffit à supprimer les e-mails. Les 400, 409 et 422 pouvaient donc légitimement rester journalisés (et 401, 403 aussi, techniquement). Voir m1.

### 3.4 Autres points vérifiés
- Aucun `@Disabled`, `markTestSkipped`, exclusion PHPUnit, ni seuil baissé.
- Le fichier `.github/workflows/backend.yml` n'est pas modifié.
- Aucun secret ni donnée personnelle dans ce rapport.

## 4. Points mineurs
- **m1 (décision BackAli, avant T2)** : `monolog.yaml:39` exclut 400, 401, 403, 409 et 422, ce que le but ne demande pas (voir §3.3). Avec ce réglage, la lecture d'un échec en exploitation perd le message serveur de ces 4xx.
  - Proposition : ne garder que `[404, 405]` d'origine (ou y ajouter 401 et 403 si l'on veut moins de bruit), et laisser 400, 409 et 422 journalisés puisque `security` n'est plus dans le tampon.
  - Compromis : plus de lignes dans les journaux pour les 4xx, mais plus de diagnostic. À arbitrer par Paul ou BackAli ; aucune fuite d'e-mail dans les deux cas (test vert dans la variante).
- **m2** : la sonde du test 3 ne journalise qu'un WARNING synthétique ; aucun WARNING réel du canal `security` n'est exercé. Idem, la détection ne couvre pas un jeton JWT (charge en base64) ni une adresse en `%40`. À compléter par un cas (limitation de débit, par exemple) ou une assertion sur les en-têtes.
- **m3** : le test 4 (401) est déjà vert avant le correctif ; c'est un garde-fou, non une preuve.
- **m4** : la 500 du test 2 dépend de `S3FileStorage` et d'un port fermé. Un jour où la route attrape l'exception (502, par exemple), le test échouera sans que la configuration soit en cause. Prévoir un autre déclencheur (route de test dédiée en dehors de `prod`, interdite car code conditionné).
- **m5** : un échec de `proc_open` laisse les fichiers `n1-out-*` et `n1-err-*` dans le répertoire temporaire du conteneur. Impact nul en CI.

## 5. Intégrité des tests
- `git diff f52a140..HEAD -- backend/tests backend/phpunit.dist.xml backend/.env.test` : **vide** (0 ligne).
- `git diff fe15fd5..HEAD` : `monolog.yaml` seulement, plus les deux fichiers du commit de tests.
- Aucun `@Disabled`, aucune exclusion Surefire ou PHPUnit, aucun seuil baissé, aucun code de production conditionné aux tests.

## 6. Suites
1. Décision m1 (BackAli ou Paul) : réduire ou conserver les codes exclus.
2. Déploiement de `api` : hors fenêtre de bascule de T1 et de ses 48 h (exit-paul §2). Après déploiement, vérifier sur stderr de `api` : plus de ligne `Authenticator successful` ni de jeton avec e-mail.
3. Aucun re-test nécessaire pour m2 à m5.
