# Ordre de travail — gateway, tranche G0 (socle, non routé)

Auteur : Paul, 16/12/2026. Cadrage : [phase-7-gateway-cadrage.md](phase-7-gateway-cadrage.md). Statut : **prêt pour l'étape 0 de BackAli**, à valider avec les décisions DP-GW-1 à 3.
Effet sur l'exploitation : **aucun**. Aucune clé n'est ajoutée à `taskora-upstream` et le profil compose `gateway` n'est pas activé.

## 1. Portes

| Porte | Contenu |
|---|---|
| P1-G0, avant les tests | DP-GW-1, 2, 3 consignées dans decisions.md ; étape 0 de BackAli : ADR `G-ADR-1..n` dans backend-hexagonal.md (nouveau §13), contrat `docs/contracts/openapi/gateway.yaml` (erreurs propres : 401, 502, 503, 504 ; aucune route métier propre) |
| P2-G0, sortie | Scénarios critiques de G0 `validé` ; revue sans bloquant ; CI `gateway-service`, `gateway-security` verte ; image construite et démarrée sur une pile jetable |

## 2. Périmètre

1. Module `services/security-jwt` : extraction **par copie** du filtre `LexikCompatibleJwtFilter` d'identity-service (algorithme, messages, précédence d'A1 point 3), sans dépendance web, pour pouvoir servir à la fois en réactif (gateway) et en servlet (services). La table de cas SC-IDENT-010 / SC-BOARD-020 est rejouée contre le module, par un **nouveau** test. Les services ne sont **pas** migrés vers le module en G0 : aucun fichier de identity, board, attachment ni notification n'est touché.
2. Module `services/gateway` (Spring Cloud Gateway, train 2026.0.0 du BOM) :
   - routes par prédicats, chargées depuis un fichier d'amonts au format de `web_upstreams` (DP-GW-3), relu à chaud ; amont par défaut `api:80` ;
   - filtre 401 Lexik (SC-GW-003) sur toutes les routes sauf les routes publiques (SC-GW-004) ;
   - suppression des en-têtes d'identité et du secret interne entrants (SC-GW-005) ;
   - aucune route vers `/internal/**` ni `/api/internal/**` (SC-GW-006) ;
   - relais en flux, sans tampon de corps ni réécriture de `Location` (SC-GW-002, NF-GW-3) ;
   - erreurs d'amont 502, 503, 504 (SC-GW-009) ;
   - journaux sans secret (SC-GW-011).
3. Interrupteur E9 présent mais **non implémenté** en G0 (G1).
4. Dockerfile durci (NF-GW-4) et service compose `gateway` sous le profil `gateway`, non activé, demandé à Manuel-infra : **seul écrivain des fichiers compose et nginx**.

## 3. Scénarios de G0

| Scénario | Priorité | Validation en G0 |
|---|---|---|
| SC-GW-001 | critique | intégration : WireMock par amont, table de routage générée depuis les expressions de `frontend/nginx.conf` et comparée |
| SC-GW-002 | critique | intégration : corpus réduit (301/302, 204, HEAD, 100 Mio en flux, `%2F`, crochets) ; miroir complet en G1 |
| SC-GW-003 | critique | unitaire (module `security-jwt`) et sécurité (gateway) |
| SC-GW-004, 005, 006 | critique | API et sécurité |
| SC-GW-009, 011 | important | intégration et sécurité |
| NF-GW-1 | — | mesure indicative sur pile jetable (bloquante seulement en G1) |

## 4. Circuit

BackAli (étape 0) → BackTesteur (tests rouges, commit `test(gateway)`) → BackCodeur (`feat(gateway)`, sans toucher aux tests) → BackReviewer (`docs/reviews/<date>-gateway-g0.md` : Sonar, Checkstyle, Spotless, OpenRewrite, ArchUnit, intégrité des tests) → recette de BackAli → validation de Paul.

Manuel :
- jobs CI `gateway-service` et `gateway-security` (Trivy, Dependency-Check) ;
- profil compose `gateway` ;
- mesure mémoire (NF-GW-2) sous le verrou Docker partagé.

Règles communes : worktree propre, verrou Docker, aucune action sur la pile `taskora`, aucun test existant modifié, aucun secret lu.

## 5. Estimation

Taille comparable à T0 de notification : un module neuf, aucun accès SQL. Le travail porte surtout sur la table de routage et sur la transparence en flux.
