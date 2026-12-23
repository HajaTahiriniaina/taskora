# Demande CI et compose — gateway, tranche G0 (BackAli, 17/12/2026)

Destinataire : Manuel. Ordre de travail : [phase-7-gateway-workorder-g0.md](../../specs/phase-7-gateway-workorder-g0.md). Architecture : backend-hexagonal.md §14 (G-ADR-1 à 9). Branche : `feat/gateway-g0`. **Aucun effet sur l'exploitation** : rien n'est routé, aucune clé ajoutée à `taskora-upstream`.

## 1. Zone `gateway` du job `changes` (ci.yml)
`^(services/gateway/|services/security-jwt/|services/pom\.xml$|services/config/|services/\.mvn/|services/mvnw|docs/contracts/openapi/gateway\.yaml$|frontend/nginx\.conf$|frontend/docker/taskora-upstream$|\.github/workflows/gateway-(service|security)\.yml$)|^\.github/actions/maven-mirror/`
(`frontend/nginx.conf` et `taskora-upstream` : la table de routage de SC-GW-001 est générée depuis eux.) Ajouter les deux jobs à `ci-gate`.

## 2. `gateway-service.yml` (nouveau, sur le modèle de `notification-service.yml`)
1. `gateway-build` : `./mvnw -B -ntp -pl security-jwt,gateway -am verify` (JDK 25 Temurin, cache Maven, miroir `maven-mirror`). Aucun service Testcontainers (WireMock embarqué). Rapports : `**/target/surefire-reports`, `**/target/failsafe-reports`, `**/target/site/jacoco*` en artefacts (7 jours). Seuil JaCoCo du parent (inchangé).
2. `gateway-quality` : `./mvnw -B -ntp -pl security-jwt,gateway -am clean -Pquality verify -DskipTests -DskipITs`, puis `./mvnw -B -ntp -pl security-jwt,gateway rewrite:dryRun` (échec si un changement est proposé, comme pour les autres services).
3. `gateway-sonar` : `./mvnw -B -ntp -pl security-jwt,gateway -am verify sonar:sonar` (ignoré sans `SONAR_TOKEN`), clés de projet `taskora-gateway` et `taskora-security-jwt`.
4. `gateway-image` : `docker build -f services/gateway/Dockerfile services` (contexte `services`, comme les autres), **sans publication** ; puis démarrage jetable : `docker run -d --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges -e JWT_PUBLIC_KEY_PATH=/keys/public.pem -v <clé de test générée dans le job>:/keys:ro <image>` ; attente de `/actuator/health` = `UP` en moins de 10 s (NF-GW-5) ; `docker inspect` : `User` ≠ `0`/`root`. Clé de test : `openssl genpkey -algorithm RSA` dans le job, jamais un secret du dépôt.

## 3. `gateway-security.yml` (nouveau)
- Trivy sur l'image `gateway-image` : HIGH/CRITICAL corrigeables = 0 (échec sinon), rapport SARIF en artefact.
- OWASP Dependency-Check sur `security-jwt` et `gateway` : `failBuildOnCVSS=7`, même configuration et même cache NVD que `notification-security`.

## 4. Compose (Manuel-infra, seul écrivain de compose)
Service `gateway`, **profil `gateway` non activé** : build `services/gateway/Dockerfile`, `read_only: true`, `tmpfs: /tmp`, `cap_drop: [ALL]`, `security_opt: [no-new-privileges:true]`, `user: "10001"`, réseau `backend` seul, **aucun port publié**, volumes `jwt_keys` (clé publique) et `web_upstreams` en **lecture seule** (`GATEWAY_UPSTREAMS_FILE=/etc/taskora-upstreams/upstreams.conf`), healthcheck `/actuator/health`. `mem_limit` provisoire 512m, à fixer par NF-GW-2 (1,3 × pic mesuré sous le verrou Docker partagé, `memswap_limit` égal). Aucune modification de nginx ni de `taskora-upstream` en G0.

## 5. Risques de conflit signalés
- `services/pom.xml` : deux profils ajoutés à la suite de `notification-module` ; `feat/import-t0` ajoutera vraisemblablement un profil au même endroit (conflit textuel trivial, garder les deux).
- `ci.yml` : nouvelle zone et entrées `ci-gate`, au même endroit que la zone d'import ; même résolution.
