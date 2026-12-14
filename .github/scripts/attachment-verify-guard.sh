#!/usr/bin/env bash
# Garde « tests réellement exécutés » de attachment-build (docs/ci/requests/backend.md AT9.5), après
# « ./mvnw … verify ». Lancé depuis services/attachment-service/. Chaque rapport attendu existe, avec
# au moins un test et aucun ignoré ; les tests du tag « volume » ont réellement été joués.
set -euo pipefail

errors=0
note() {
  echo "::error::$1"
  errors=$((errors + 1))
}

check() { # <dossier des rapports> <paquet.Classe>
  local report="target/$1/TEST-com.taskora.attachment.$2.xml" head
  if [ ! -f "$report" ]; then
    note "$2 : rapport absent"
    return
  fi
  head="$(grep -m1 '<testsuite ' "$report" || true)"
  grep -qE ' tests="[1-9][0-9]*"' <<< "$head" || note "$2 : aucun test exécuté"
  grep -q ' skipped="0"' <<< "$head" || note "$2 : tests ignorés"
}

for class in LocalDeliveryIT S3DeliveryIT S3PublicDeliveryIT LocalRangeOracleIT UploadPathSecurityIT \
  UploadPublicAccessIT LocalContentIT S3ContentIT ContentIdOracleIT T1AccessMatrixIT StorageFailureIT \
  LocalStreamingIT S3StreamingIT IdentityTokenContentIT; do
  check failsafe-reports "adapter.in.web.$class"
done
for class in adapter.out.persistence.DownloadNameQueryIT adapter.out.persistence.JdbcUserDirectoryIT \
  adapter.in.cli.VerifyCommandIT security.LogHygieneIT security.LogHygieneWebIT; do
  check failsafe-reports "$class"
done
for class in architecture.ArchitectureT1Test application.service.DeliverUploadServiceTest \
  application.service.AuthenticatedUserResolverTest contract.T1FixturesIdentityTest \
  adapter.in.web.RedirectBodyOracleTest domain.model.SymfonyCacheControlTest; do
  check surefire-reports "$class"
done

volume() { # <Classe> <méthode…>
  local report="target/failsafe-reports/TEST-com.taskora.attachment.adapter.in.web.$1.xml" method
  shift
  for method in "$@"; do
    grep -qE "<testcase name=\"[^\"]*$method" "$report" 2> /dev/null \
      || note "$(basename "$report" .xml) : test volume « $method » non joué"
  done
}
volume LocalStreamingIT hundredMib twentyConcurrent clientCut
volume S3StreamingIT hundredMib twentyConcurrent clientCut
volume LocalDeliveryIT centMio

if [ "$errors" -gt 0 ]; then exit 1; fi
echo "Tests T1 réellement exécutés : classes attendues présentes, aucun test ignoré, volume joué."
