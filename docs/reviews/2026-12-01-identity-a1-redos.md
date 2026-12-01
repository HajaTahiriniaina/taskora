# Revue BackReviewer : correctif A1, ReDoS du validateur e-mail d'identity (01/12/2026)

Origine : [relecture de `fa493a2`](2026-12-01-board-post-review-fa493a2.md), A1.
Périmètre : `6b78ee2..4782fa1`.

| Commit | Auteur (rôle) | Objet |
|---|---|---|
| `5c8903d` | BackReviewer | rapport d'origine d'A1 |
| `bac62ea` | BackTesteur | `PhpEmailValidatorBoundedTimeTest`, `RegisterEmailBoundedTimeIT`, `EmailValidatorVectors` (identity) ; `PhpEmailValidatorTest` et copie de `EmailValidatorVectors` (board) |
| `fa2801b` | BackAli | ADR A16 révisée, A16 bis (écart M1), registre des écarts, suites de phase 1, traçabilité |
| `4782fa1` | BackCodeur | port du validateur linéaire de board dans identity, `matches` privée, exclusion Sonar `e3` retirée |

## 1. Verdict

**ACCEPTÉ.** Aucun point bloquant.

- Le port est fidèle à board `fa493a2`. Les deux classes ne diffèrent que par le paquet et la visibilité.
- La faille A1 est corrigée : le temps de calcul est linéaire, et l'entrée adversariale d'origine (`a"` × 26 + `@`, 15 s avant le correctif) prend maintenant quelques microsecondes.
- Les tests sont solides et ne sont pas affaiblis. Ils couvrent l'API d'inscription publique, et leurs vecteurs directs sont confirmés par PHP 8.4.28.
- Le retrait de `e3` est légitime.
- Réserve de procédure : l'écart M1 (A16 bis) est rédigé comme « Accepté », alors que l'utilisateur ne l'a pas encore validé (m1). Cette réserve ne touche pas au correctif de sécurité.

## 2. Contrôles outillés

Maven dans `eclipse-temurin:25-jdk`. La worktree entière est montée, avec un volume `.m2` jetable `review-a1-m2`, `-e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal` et le socket Docker. Aucun `.env` n'a été lu. Aucun projet compose n'a été démarré ni touché.

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Spotless, Checkstyle, Checker Framework | `./mvnw -pl identity-service,board-service -am clean -Pquality verify -DskipTests -DskipITs` | BUILD SUCCESS | 0 |
| OpenRewrite | `./mvnw -pl identity-service,board-service rewrite:dryRun` (Spring Boot 4, Java 25, CommonStaticAnalysis) | BUILD SUCCESS | 0 (« Applying recipes would make no changes ») |
| Tests et couverture | `./mvnw -pl identity-service,board-service -am clean verify` (hors `compat`) | BUILD SUCCESS, du premier coup | identity : unitaires 734/734, IT 257/257 ; board : unitaires 438/438, IT 456/456 ; « All coverage checks have been met » (×2) |
| Linéarité (harnais jetable) | `matches` d'identity par réflexion, sans la borne de 320 octets | conforme | 0 (§3.2) |
| Vecteurs contre PHP | `filter_var` dans `dunglas/frankenphp:1-php8.4-alpine` (PHP 8.4.28, PCRE 10.44), `--rm` | conforme | 0 écart sur 23 vecteurs directs + 2 694 entrées des familles |
| Sonar | SonarQube jetable lancé, puis arrêté : la VM Docker n'a que 2,6 % de disque libre, et Elasticsearch passe en lecture seule (« flood stage watermark ») | non exécuté | raisonnement explicite au §4, confirmation à faire (m3) |
| OWASP Dependency-Check | non relancé : aucune dépendance modifiée (`services/pom.xml` ne touche qu'aux propriétés Sonar) | — | — |

Remarque sur les compteurs de board : la base relue le 01/12 (`9cc4ddd`) contenait `CommandsDoNotMigrateIT` (3 IT) et `NginxClaimListenerStaticTest`. Ces tests sont absents de `6b78ee2`, qui ne descend pas de `9cc4ddd`. Aucun test n'est retiré dans `6b78ee2..4782fa1`.

## 3. Points prioritaires

### 3.1 Fidélité du port

Comparaison par `diff` de `git show fa493a2:…/board/…/PhpEmailValidator.java` et de la classe d'identity, après neutralisation du nom de paquet. Il y a exactement deux écarts :

```
< final class PhpEmailValidator {          > public final class PhpEmailValidator {
<   static boolean matches(String s) {     >   private static boolean matches(String s) {
```

- La classe de board est inchangée entre `fa493a2` et `4782fa1`.
- `public` est conservé, comme avant le correctif. L'API d'identity ne change pas : seul `isValid` est consommé (`Email.java:20`).
- `matches` devient privée dans identity, ce qui empêche tout appel qui contournerait la borne de 320 octets. Dans board, elle reste visible dans le paquet pour le test de 2 Mo.
- La borne de 320 octets est appliquée avant tout traitement (`PhpEmailValidator.java:88-91`), comme l'exige A16.

### 3.2 Linéarité, mesurée sur la classe d'identity

J'ai repris le harnais de la revue précédente sur la classe d'identity compilée seule, avec `matches` appelée par réflexion et `-Xss512k`. Ces mesures ont été faites pendant qu'un `clean verify` tournait en parallèle, donc sur une machine chargée.

- **Entrées de 2 Mo** : 112 entrées, soit les 12 familles des tests plus 10 unités × 10 enveloppes. Unités : `a`, `"`, `\`, `\"`, `"\a"`, `a.`, `a-`, `1:`, `a"`, `"a`. Enveloppes : `@`, `x@…]`, `""@…`, `[IPv6:`, guillemets ouverts. Le pire cas mesure 86 ms (67 ms avec un tas fixe). Toutes les entrées sont refusées.
- **Progression de 1 à 8 Mo** : la courbe est au plus linéaire. Le pire cas va de 0,1 ms à 34 ms, et ce saut vient de l'allocation de `int[n]` par `countedLimitsHold` et du ramasse-miettes, pas d'un retour arrière. La pile est constante : aucune récursion.
- **Familles de 1 à 400 octets passées à `isValid`** (même parcours que `PhpEmailValidatorBoundedTimeTest`) : de 1,8 à 8,0 ms par famille complète (100 à 400 entrées).
- **Vecteur d'A1** : `a"` × k + `@`, pour k = 20, 26, 89 et 159 (jusqu'à 319 caractères), coûte de 2 à 32 µs. Avant le correctif, k = 26 prenait 14 995 ms.
- **Golden** : `php-filter-validate-email.json` contient **154 cas**. Le « 155 » annoncé correspond aux 154 cas plus le test `goldenIsLargeEnough`. Les 154 cas passent dans identity (`PhpEmailValidatorTest`, 155/155 tests) et dans board (`PhpEmailValidatorTest`, sans filtre).

### 3.3 Tests

- **Intégrité** :
  - `bac62ea` n'ajoute que des fichiers.
  - `git diff bac62ea..4782fa1 -- 'services/**/src/test/**'` est vide.
  - Aucun `@Disabled`, aucune exclusion Surefire ou Failsafe, aucun seuil JaCoCo modifié, aucun code de production conditionné aux tests.
- **Couverture de l'API** : `RegisterEmailBoundedTimeIT` passe par la vraie chaîne MockMvc → `SecurityConfig` (`permitAll`) → `RegisterUserService` → `Email.fromRegistration`.
  - L'entrée fait 179 caractères, donc elle n'est pas modifiée par la troncature à 180.
  - Le test vérifie la réponse 400, le message, et l'absence de compte créé.
- **Limites de temps** :

  | Test | Budget | Mesure | Marge | Ancien code |
  |---|---|---|---|---|
  | Familles identity et board | 1 s | 8 ms au pire | > 100 fois | dépasse 1 s dès 45 octets |
  | IT d'inscription (après une requête d'échauffement) | 2 s | 50 ms | 40 fois | 2^89 étapes |
  | Board, entrée de 2 Mo sur `matches` | 1 s | 27 à 86 ms selon la charge | 12 à 37 fois | — |

  Le test de 2 Mo de board est le plus serré (m4). Aucun test ne paraît instable en CI chargée, et les justifications sont écrites dans la Javadoc des tests.
- **`assertTimeoutPreemptively`** : en cas d'échec, le fil reste actif (la Javadoc l'indique). C'est acceptable, car le test est alors rouge de toute façon.
- **Vecteurs directs** : les 23 attendus de `EmailValidatorVectors` sont identiques à ce que renvoie `filter_var` (PHP 8.4.28, PCRE 10.44, entrées passées en octets UTF-8). Les 2 694 entrées des familles sont aussi refusées par PHP.
- **Copies** : les deux `EmailValidatorVectors` sont identiques, au paquet et au retour à la ligne de la Javadoc près.

### 3.4 Retrait de `e3` et règles Sonar S5998 et S5852

Le retrait est légitime. L'expression signalée n'existe plus. Les trois `Pattern` qui restent (`LITERAL_PLAIN`, `LITERAL_IPV6_COMPRESSED`, `LITERAL_IPV6_V4_COMPRESSED`) ne s'appliquent qu'au corps d'un littéral `[...]`, et ne contiennent que des répétitions bornées : `{1,4}`, `{7}`, `{5}`, `{0,5}`, `{0,3}`, `{3}`, `{2}`, `?`.

- **S5998** (débordement de pile) ne vise que les répétitions non bornées (`*`, `+`, `{n,}`) d'un groupe ou d'une alternance. Il n'y en a aucune, donc la règle n'a rien à relever.
- **S5852** (retour arrière polynomial ou exponentiel) suppose une répétition non bornée sur un sous-motif ambigu. Ici, le nombre de chemins possibles est fini et ne dépend pas de la longueur de l'entrée : un `matches()` consomme au plus environ 45 caractères avant d'échouer.
- La liste des exclusions est `e1,e2` (`services/pom.xml:78`), ce qui est conforme à A16 : `e3` n'est pas réintroduit.
- Cette conclusion repose sur un raisonnement, pas sur une analyse outillée (m3).

### 3.5 Cohérence de l'ADR A16 révisée

Sur le fond, l'ADR est cohérente avec le code. Elle décrit une analyse initiale invalidée, le constat, la correction par le validateur linéaire de board, les tests de référence (`bac62ea`) et une revue manuelle obligatoire de `PhpEmailValidator.java` dans les deux services. Les points (1) à (5) de cette revue sont vérifiés ci-dessus. Écarts de rédaction relevés (m2) :
- Le « Sort de `e3` » est écrit au conditionnel (« est retirée dès lors que… ; à défaut, elle est conservée »), alors que `4782fa1` l'a retirée. L'état réel n'est pas consigné.
- Le paragraphe « Décision » énumère toujours `e3` parmi les entrées, sans dire qu'elle n'existe plus.
- Le critère (2), « aucune alternance pouvant se chevaucher », est plus strict que le code : `IPV4_PART` (`(?:25[0-5])|…|(?:[1-9]?[0-9])`) a des alternatives qui partagent un préfixe. C'est sans risque, puisque rien n'est répété sans borne, mais le critère est littéralement enfreint.

## 4. Points bloquants

Aucun.

## 5. Points mineurs

- **m1 — Statut de M1 (A16 bis) présenté comme décidé.**
  - Où : `docs/architecture/backend-hexagonal.md` (A16 bis, « Décision (BackAli) : écart accepté ») ; `docs/specs/README.md` (registre, « **Accepté** (BackAli, 01/12/2026) ») ; `docs/specs/phase-3-board-service.md` §9.3 ; A15 « Conséquences ».
  - Problème : la décision attend encore la validation de l'utilisateur.
  - Correction attendue : écrire « proposé, en attente de validation de l'utilisateur » jusqu'à son accord. Ensuite, ajouter le vecteur de M1 (attendu « valide ») dans les deux `EmailValidatorVectors`, comme le prévoit l'ADR. Il en est volontairement absent aujourd'hui.
- **m2 — Rédaction d'A16** (§3.5).
  - Correction attendue : écrire au présent « `e3` retirée le 01/12/2026 (`4782fa1`), liste `e1,e2` » ; corriger le paragraphe « Décision » ; reformuler le critère (2) en « aucune répétition non bornée de groupe ou d'alternance ».
  - Dans `services/pom.xml:75-76`, « e2 couvre tout son fichier : revue manuelle obligatoire de ces fichiers » devrait être au singulier.
- **m3 — Confirmation Sonar.**
  - L'absence de S5998 et S5852 sur la classe d'identity est établie par raisonnement (§3.4), pas par l'outil.
  - Correction attendue : à la prochaine analyse (SonarCloud ou SonarQube de l'environnement), vérifier qu'aucun S5998, S5852 ni hotspot ne remonte sur `identity/domain/model/PhpEmailValidator.java`. S'il en remonte un, appliquer la règle d'A16 : ne pas réintroduire `e3` sans ADR.
  - Infrastructure : il reste 1,5 Go de disque libre sur la VM Docker, ce qui empêche de lancer un SonarQube local.
- **m4 — Marge du test de 2 Mo de board** (`PhpEmailValidatorTest#largeAdversarialInputIsLinear`, 1 s).
  - Constat : j'ai mesuré jusqu'à 86 ms sur une machine chargée, avec un premier passage sans JIT et une allocation de 8 Mo par entrée.
  - Correction attendue : la marge suffit aujourd'hui. Si ce test devient instable en CI, porter le budget à 2 s plutôt que réduire l'entrée.
- **m5 — Le cas « au-delà de la borne » d'identity n'est couvert que par board.** La nouvelle exigence d'A16 prévoit un test direct de la méthode d'évaluation au-delà de la borne, mais `matches` est privée dans identity. C'est acceptable tant que le critère (5) d'A16 (classes identiques, vérifiées par `diff`) est contrôlé à chaque revue, ce que fait le §3.1. La factorisation recommandée (m3 de la revue précédente) supprimerait cette dépendance.

## 6. Intégrité des tests

- `git diff --name-status 6b78ee2..bac62ea` : les seuls ajouts sont les cinq fichiers de test cités et le rapport d'origine.
- `git diff bac62ea..4782fa1 -- 'services/**/src/test/**'` est vide : le code n'a touché aucun test.
- Aucun `@Disabled`, aucune modification de `test.excludedGroups`, des exclusions Surefire ou Failsafe, ni des seuils JaCoCo.
- Aucune branche de production ne dépend des tests. La seule différence de visibilité (`matches` privée) rend la classe plus fermée, pas plus ouverte.

## 7. Nettoyage

- Supprimés : le volume `review-a1-m2` ; les conteneurs `review-a1-quality`, `review-a1-rewrite`, `review-a1-verify`, `review-a1-bench`, `review-a1-dump` et `review-a1-php` (tous lancés avec `--rm`) ; le conteneur `review-a1-sonar` et ses volumes anonymes (`docker rm -f -v`) ; les conteneurs Testcontainers (Ryuk, aucun restant).
- Le harnais et les vecteurs exportés sont effacés du répertoire temporaire de session.
- Aucun autre projet Docker n'a été touché, aucun `.env` n'a été lu, rien n'a été poussé.
