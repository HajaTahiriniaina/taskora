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
