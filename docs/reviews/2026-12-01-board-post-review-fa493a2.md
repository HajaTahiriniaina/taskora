# Revue BackReviewer : commits fusionnés après la boucle 2, `fa493a2` et `b4c4d2d` (01/12/2026)

Origine : [avis de sortie de T1](2026-12-01-board-t1-exit-paul.md) et `docs/specs/traceability.md`, écart 5. Ces deux commits sont entrés dans `main` par la PR #12 (`6b78ee2`) après la [revue de la boucle 2](2026-11-27-board-t0-t1.md), sans rapport BackReviewer.
Base relue : `9cc4ddd`.

| Commit | Objet | Fichiers |
|---|---|---|
| `fa493a2` | fix(board): corrections SonarCloud | `PhpEmailValidator` (+329/−52 au total sur 4 fichiers), `BoardCliRunner`, `RawJsonBody`, `SecurityConfig` |
| `b4c4d2d` | fix(board): ordres de Symfony (C2) | `JdbcBoardReadModel` (4 lignes) |

Les modifications de tests annoncées dans le contexte (tests sans assertion, fuseau d'`OutboxRelayIT`) ne sont **pas** dans `fa493a2`. Elles sont dans `e34ca72`, que Paul a déjà vérifié ; je l'ai relu aussi (§5).

## 1. Verdict

**ACCEPTÉ** pour `fa493a2` et `b4c4d2d` : aucun point bloquant dans leur périmètre.

- La réécriture de `PhpEmailValidator` est **équivalente à l'ancienne expression régulière**. Elle **supprime un retour arrière exponentiel réel**, qui existait avant le commit (§3.2). Le temps d'exécution est linéaire.
- L'équivalence avec PHP n'est pas totale. PHP rejette certaines adresses quand la limite de retour arrière de PCRE est atteinte (`pcre.backtrack_limit`). Ni l'ancienne ni la nouvelle classe Java ne reproduisent ce rejet. L'écart existait déjà, le commit ne l'a pas créé ; une décision est à prendre (M1).
- **Alerte de sécurité hors périmètre, à traiter en priorité** (A1). `identity-service` utilise toujours l'ancienne expression, identique octet pour octet à celle que `fa493a2` remplace dans board. On peut l'atteindre sans authentification par `POST /api/auth/register`. Une adresse de 53 caractères y coûte 15 s de CPU, et le coût double tous les 2 caractères.

## 2. Contrôles outillés

Maven dans `eclipse-temurin:25-jdk`, worktree entière montée, volume `.m2` jetable `review-fa493a2-m2` (supprimé), `TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal`, socket Docker pour Testcontainers. PHP 8.4.28 (PCRE 10.44, même version que le golden d'identity) dans un conteneur jetable `dunglas/frankenphp:1-php8.4-alpine` lancé avec `--rm`. Aucun `.env` lu. Aucun projet compose démarré ni touché.

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Spotless, Checkstyle, Checker Framework | `./mvnw -pl board-service -am clean -Pquality verify -DskipTests -DskipITs` | BUILD SUCCESS | 0 |
| OpenRewrite | `./mvnw -pl board-service rewrite:dryRun` | BUILD SUCCESS | 0 (« Applying recipes would make no changes ») |
| Tests et couverture | `./mvnw -pl board-service -am clean verify` | BUILD SUCCESS | unitaires 244/244, IT 459/459, « All coverage checks have been met » |
| Différentiel PHP / Java | harnais jetable (§3.1) | 0 écart sur 1 597 871 entrées | 25 écarts sur un corpus ciblé (M1) |
| Complexité | entrées adversariales de 2 Mo sur `matches` (sans la borne de 320 octets) | ≤ 27 ms par entrée | 0 |
| Sonar | non relancé (pas de SonarQube local pour ce lot ; SonarCloud cité par le commit) | — | voir M3 |
| OWASP Dependency-Check | non relancé : aucun `pom.xml` modifié par les deux commits | — | — |

Suites ciblées dans le `verify` : `InvitationEmailTest` (131 cas), `VerifyInvariantsIT` (14) et `CommandsDoNotMigrateIT` (3) pour `BoardCliRunner`, `JwtSecurityIT` (33), `OutboxRelayIT` (13), `ListMyBoardsIT`, `TrashBoardIT`, `GetBoardIT` et `DateCompatibilityIT` pour `b4c4d2d`. Toutes sont vertes.

## 3. `PhpEmailValidator` (priorité)

### 3.1 Équivalence

Lecture du code, correspondance avec l'expression de `php_filter_validate_email` :
- **Partie locale** (`localPartEnd`, `wordEnd`) : l'atome ne contient ni `.`, ni `@`, ni `"`, et la chaîne entre guillemets se ferme au premier `"` non échappé. L'expression d'origine n'a donc qu'une seule découpe possible, et l'analyse déterministe la retrouve. Échappements conformes : `\x5C[\x00-\x7F]` dans la chaîne, `[\x00-\x7E]` dans `COUNTED`. `/i` ne concerne que l'ASCII, comme PCRE sans `u` et Java sans `UNICODE_CASE`.
- **Lookaheads `COUNTED{255,}` et `COUNTED{65,}@`** (`countedLimitsHold`) : la programmation dynamique calcule le nombre maximal d'unités pour chaque préfixe. Elle est exacte, puisque l'extension d'un préfixe ne dépend que de sa position.
- **Nom d'hôte** (`isHostname`) : labels `[a-z0-9](-|[a-z0-9])*[a-z0-9]`, 63 caractères au plus (lookahead `[^.]{64,}`), au moins deux labels, dernier label commençant par une lettre. La forme `xn--` est couverte par la forme générale. C'est conforme.
- **Littéraux IP** (`isLiteral`, `hexPairs`) : les deux lookaheads négatifs sont remplacés par un comptage des paires `hexa:` et `hexa]` à partir de la position qui suit `IPv6:`, `]` final compris. Les paires ne peuvent pas se chevaucher, donc le compte est exact. Le `.` du lookahead PHP ne franchit pas `\n`, mais un corps reconnu ne peut pas contenir `\n`. C'est conforme.
- La borne de 320 octets est toujours appliquée avant toute expression (`isValid`, l. 89). L'exigence d'A16 est donc respectée.

Différentiel reproduit (harnais jetable : copie de l'ancienne classe, de la nouvelle classe, et `filter_var` dans un conteneur PHP 8.4.28) :

| Corpus | Entrées | Valides selon PHP | Écarts PHP / nouvelle classe | Écarts PHP / ancienne classe |
|---|---|---|---|---|
| Aléatoire guidé par la grammaire (atomes, guillemets, échappements, `\0`, `\n`, octets ≥ 0x80, labels de 62 à 65 caractères, `xn--`, IPv4/IPv6 mutés, bornes 64/65, 254/255 unités et 319/320/321 octets) | 1 000 000 | 77 622 | **0** | non mesuré : l'ancienne expression se bloque sur une partie du corpus (§3.2) |
| Exhaustif, toutes les chaînes de 0 à 6 caractères sur `a . @ " \ - 1 [ ]` | 597 871 | 50 | **0** | **0** |
| Ciblé « mots entre guillemets répétés » (M1) | 64 | — | **25** | n/a (exponentiel) |

L'auteur annonçait « 0 différence sur 3,56 M entrées ». Sur les corpus généraux, c'est cohérent avec mes mesures. Mais l'affirmation « équivalent au validateur PHP/Symfony » est trop forte : voir M1.

### 3.2 Complexité et retour arrière

- **Ancienne expression (avant `fa493a2`, toujours en place dans identity)** : elle subit un retour arrière exponentiel dans le lookahead `(?!COUNTED{65,}@)`. Chaque `"` placé entre deux caractères peut se rattacher à l'unité de gauche ou à celle de droite, ce qui fait 2^k découpages. Mesures sur `"a\"".repeat(k) + "@"`, en dessous de la borne de 320 octets :

  | k | Longueur | Ancienne expression | Nouvelle classe |
  |---|---|---|---|
  | 20 | 41 | 228 ms | 18 µs |
  | 22 | 45 | 916 ms | 14 µs |
  | 24 | 49 | 3 736 ms | 22 µs |
  | 26 | 53 | 14 995 ms | 38 µs |

  La borne de 320 octets ne protège donc pas. L'analyse S5998 d'A16 (« risque négligeable ») ne vaut que pour la pile, pas pour le temps de calcul.
- **Nouvelle classe** : tous les parcours sont linéaires et n'utilisent qu'une pile constante. Les trois expressions restantes ne contiennent que des répétitions bornées (`{1,4}`, `{0,5}`, `{3}`). Sur des entrées de 2 Mo passées à `matches` sans la borne (114 entrées : `a`, `"`, `\`, `\"`, `"\a"`, `a.`, `a-`, `1:`, `[IPv6:` + 2 Mo, `""@` + 2 Mo de labels pour contourner les compteurs), aucune ne dépasse 27 ms. L'entrée de 2 Mo annoncée par l'auteur est donc confirmée.

### 3.3 Lisibilité

La Javadoc de classe relie chaque méthode au fragment d'expression qu'elle remplace. Les constantes sont nommées et les méthodes courtes. La lisibilité est correcte pour un port à l'octet près. Seule réserve : la logique de `extendUnit`/`reach` reste dense (m2).

### 3.4 Couverture par les tests

- Aucun test n'a été modifié par `fa493a2`.
- Le validateur n'est testé qu'indirectement, par `InvitationEmailTest.phpGolden`. Ce test réutilise le golden d'identity **filtré** : 180 caractères au plus, sans `\0`, sans `\x0B`, sans caractère au-dessus de 0x7F.
- JaCoCo sur la classe : 110/115 lignes et 183/208 branches. Lignes jamais exécutées : 90 (au-delà de 320 octets), 148 et 190 (échappement suivi d'un octet au-dessus de 0x7E ou 0x7F), 179 (mot vide), 199 (guillemet non fermé). Partielles : 128, 147, 178, 183, 189, 210, 224, 273, 281, 287, 300, 302.
- Les nouvelles branches sont donc en partie couvertes par aucun vecteur dans board (m1).

## 4. Points bloquants

Aucun dans le périmètre `fa493a2` / `b4c4d2d`.

### A1 — Alerte de sécurité hors périmètre, bloquante pour identity-service (à BackAli, priorité haute)

- **Où** : `services/identity-service/src/main/java/com/taskora/identity/domain/model/PhpEmailValidator.java`, expression `EMAIL`. Elle est atteinte par `Email.fromRegistration` (`Email.java:14`), appelé depuis `RegisterUserService.register` (l. 93), sur `/api/auth/**`, qui est en `permitAll` (`SecurityConfig.java:40-42`).
- **Problème** : déni de service par retour arrière exponentiel, sans authentification (§3.2). Une adresse comme `a"a"a"…a"@` d'environ 120 caractères, qui passe la troncature à 180 et la mise en minuscules, occupe un thread pendant un temps astronomique. La classe d'identity est identique octet pour octet à l'ancienne classe de board, sauf la visibilité `public` (vérifié par `diff`).
- **Non vérifié sur le service en marche** : je n'ai envoyé aucune requête à un service réel. La mesure vient de la même classe, isolée dans le harnais.
- **Correction attendue** : porter dans identity la classe de `fa493a2`, ou la factoriser. Ajouter un test de non-régression temporelle (`assertTimeoutPreemptively`, voir m1). Ensuite, réexaminer l'exclusion Sonar `e3` (`java:S5998` sur le validateur d'identity) dans `services/pom.xml` et le paragraphe S5998 de l'ADR A16 (`docs/architecture/backend-hexagonal.md:319`). Leur justification, « borne de 320 octets donc risque négligeable », est fausse pour le temps de calcul.

## 5. Points mineurs

- **M1 — Écart avec PHP dû à la limite de retour arrière de PCRE** (existait avant le commit, décision à prendre par Paul ou BackAli). L'expression PHP est elle aussi exponentielle sur les mots entre guillemets répétés. Quand elle dépasse `pcre.backtrack_limit` (1 000 000 par défaut), `filter_var` renvoie `false`. Java, sans limite, applique la sémantique pure et renvoie `true`. Exemple, ASCII, 47 caractères, donc atteignable par `InvitationEmail` : `"a"."a"."a"."a"."a"."a"."a"."a"@exemple.test`. PHP (Symfony) le rejette, board l'accepte.
  - Sur `("a".)×k + "a"@exemple.test`, PHP accepte pour k ≤ 6 et rejette au-delà ; Java accepte jusqu'à k = 31.
  - Avec `-d pcre.backtrack_limit=100000000`, la bascule de PHP passe de k = 6 à k = 8. C'est la preuve que le rejet vient de la limite et non de la grammaire.
  - Avant `fa493a2`, l'ancienne classe divergeait déjà (vrai après un long calcul, ou blocage). Le commit n'aggrave rien et rend le comportement déterministe.
  - Imiter la limite de PCRE (dépendante du JIT et du moteur) n'est pas raisonnable. Je recommande de **consigner l'écart comme accepté** (`decisions.md`, comme E1/U16) et d'en faire un vecteur de test documenté.
- **M2 — Affirmation du commit inexacte.** « Comportement inchangé » est vrai par rapport à l'ancienne expression. « Équivalent au validateur PHP/Symfony » ne l'est pas strictement (M1). À corriger dans la traçabilité, pas dans l'historique Git.
- **M3 — Sonar S4502 sur `board-service/.../config/SecurityConfig.java`.** La Javadoc ajoutée justifie bien la désactivation du CSRF : Bearer en en-tête, sans état, sans cookie. C'est conforme à l'analyse d'A16. Mais un commentaire ne lève pas le constat. L'exclusion `e1` ne vise que le chemin d'identity, et la liste reste `e1,e2,e3` (vérifié, `pom.xml` non modifié). Il faut soit marquer le hotspot « Safe » dans SonarCloud avec un renvoi à A16, soit ouvrir une ADR pour une exclusion `e4` (A16 interdit toute exclusion sans ADR).
- **m1 — Vecteurs de test pour le validateur de board** (BackTesteur, commit `test(board)`) :
  - ajouter un `PhpEmailValidatorTest` de board qui rejoue le golden d'identity **sans filtre** sur `isValid` ;
  - ajouter les bornes 319/320/321 octets, les échappements suivis d'un octet ≥ 0x7F, le guillemet non fermé et le mot vide (lignes non couvertes, §3.4) ;
  - ajouter un test de temps sur `"a\"".repeat(60) + "@"` et sur une entrée de 2 Mo passée à `matches` ;
  - ajouter le vecteur de M1 avec le comportement décidé.
- **m2 — Lisibilité de `countedLimitsHold`/`extendUnit`.** Un commentaire de deux lignes aiderait le prochain lecteur : il dirait que `best[p]` est le nombre maximal d'unités pavant `s[0..p)` et que `reach` permet de s'arrêter dès qu'aucun préfixe n'est prolongeable. Facultatif.
- **m3 — Deux ports divergents.** Board (parcours linéaire) et identity (expression) ne partagent plus le même code. A1 les réaligne. Ensuite, un seul module partagé, ou au minimum un même golden non filtré exécuté des deux côtés, évitera une nouvelle dérive.

### Autres fichiers de `fa493a2` (conformes)

- `BoardCliRunner` : renommage du champ (`verify` devient `invariants`) et de la méthode (`runVerify`). L'option `--board.verify` est inchangée. `VerifyInvariantsIT` et `CommandsDoNotMigrateIT` sont verts.
- `RawJsonBody` : `equals`/`hashCode` sur le contenu, et `toString` limité à la longueur. C'est une amélioration de l'hygiène des logs (pas de donnée personnelle). Le Checker Framework passe (`@Nullable Object`).
- `SecurityConfig` : ajout d'une Javadoc seulement, aucun changement de comportement. `JwtSecurityIT` est vert.

### `b4c4d2d` (confirmation)

Conforme mot pour mot au §13.2 de l'ordre de travail, aux 4 emplacements : accueil `created_at DESC, id ASC` (l. 69), membres de l'accueil `board_id, user_id` (l. 79), corbeille `deleted_at DESC, id ASC` (l. 180), membres d'un tableau `user_id` (l. 209).
- Chaque ordre est total : `id` est unique et `(board_id, user_id)` a un index unique.
- Aucune autre requête n'expose de liste de membres. `JdbcMembershipRepository.memberIds` (l. 104, `ORDER BY id`) ne sert que les destinataires et reste inchangé, comme prévu.
- Aucun fichier de test n'est touché. Les IT associées sont vertes.

## 6. Intégrité des tests

- `git show --stat fa493a2 b4c4d2d` : aucun fichier sous `src/test/`.
- `e34ca72` (relu en complément, déjà vérifié par Paul) :
  - les appels sans assertion de `BoardAccessPolicyTest` et `MembershipRulesTest` sont enveloppés dans `assertThatCode(...).doesNotThrowAnyException()`, ce qui renforce les tests ;
  - `OutboxRelayIT` compare des `Instant` (`available_at` relu en UTC) au lieu de `LocalDateTime`, avec la même sémantique.
  - Aucun `@Disabled`, aucune exclusion Surefire ou Failsafe, aucun seuil baissé.
- Aucun code de production conditionné aux tests dans les deux commits.

## 7. Nettoyage

- Supprimés : volume `review-fa493a2-m2` ; conteneurs `review-fa493a2-*` (tous lancés avec `--rm`, les deux comparaisons arrêtées à cause de l'ancienne expression ont été stoppées) ; conteneurs Testcontainers (Ryuk).
- Données du harnais (corpus de 130 Mo) effacées du répertoire temporaire de session.
- Aucun autre projet Docker touché, aucun `.env` lu, pas de push.
