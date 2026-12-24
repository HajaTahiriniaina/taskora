#!/usr/bin/env bash
# Exécute des tests « compat » de la gateway dans le conteneur docker/compat-runner, attaché au réseau
# « backend » du projet compose, Maven hors ligne (docs/ci/requests/gateway-g1.md GG1-5).
#
#   gateway-run.sh <suffixe du rapport> <Classe1,Classe2…> [options Maven, ex. -Dcompat.mirror.phase=record]
#
# Le socket Docker est monté : GatewayRoutingCompatTest commute nginx (« taskora-upstream set ») et
# arrête puis redémarre des conteneurs du seul projet jetable ; le projet « taskora » est refusé.
# Variables : PROJECT, RUNNER_IMAGE, GITHUB_WORKSPACE ; facultatives : MAVEN_ARGS, MAVEN_MIRROR_URL,
# MVNW_REPOURL, GITHUB_STEP_SUMMARY. Aucun secret n'est transmis.
#
# Garde « tests réellement exécutés », pour CHAQUE classe : rapport écrit par CETTE exécution, au moins
# un test, aucun ignoré, aucun échec, aucune erreur, et le nombre minimal de cas.
set -euo pipefail

if [ "${PROJECT:?}" = taskora ]; then
  echo "::error::PROJECT=taskora refusé : les tests compat exigent une pile jetable" >&2
  exit 1
fi

suffix="$1"
list="$2"
shift 2
extra=("$@")
reports=services/gateway/target/surefire-reports

menv=()
if [ -n "${MAVEN_ARGS:-}" ]; then menv+=(-e "MAVEN_ARGS=${MAVEN_ARGS//$GITHUB_WORKSPACE//w}"); fi
if [ -n "${MAVEN_MIRROR_URL:-}" ]; then menv+=(-e "MAVEN_MIRROR_URL=$MAVEN_MIRROR_URL"); fi
if [ -n "${MVNW_REPOURL:-}" ]; then menv+=(-e "MVNW_REPOURL=$MVNW_REPOURL"); fi

marker="$(mktemp)"
trap 'rm -f "$marker"' EXIT

status=0
docker run --rm --network "${PROJECT}_backend" \
  -v /var/run/docker.sock:/var/run/docker.sock \
  -v "${GITHUB_WORKSPACE:?}":/w -w /w/services -v "$HOME/.m2":/root/.m2 ${menv[@]+"${menv[@]}"} \
  "${RUNNER_IMAGE:?}" ./mvnw -B -ntp -o -pl gateway -am verify -Pcompat -DskipITs \
  "-Dtest=$list" -Dsurefire.failIfNoSpecifiedTests=false "-Dsurefire.reportNameSuffix=$suffix" \
  -Dcompat.project="$PROJECT" -Dcompat.web.url=http://web:80 -Dcompat.claim.url=http://web:8088 \
  -Dcompat.gateway.url=http://gateway:8080 -Dcompat.mirror.dir=/w/services/gateway/target/gateway-mirror \
  -Dcompat.disposable.stack=true ${extra[@]+"${extra[@]}"} || status=$?

minimum() {
  case "$1" in
    GatewayMirrorCompatTest) echo 1 ;;
    GatewayMirrorScopeTest) echo 1 ;;
    GatewayRoutingCompatTest) echo 8 ;;
    *) echo 1 ;;
  esac
}

# La garde s'exécute même si Maven a échoué : elle nomme les classes en cause.
guard=0
IFS=',' read -r -a classes <<< "$list"
for element in "${classes[@]}"; do
  class="${element%%#*}"
  report="$reports/TEST-com.taskora.gateway.compat.$class-$suffix.xml"
  if [ ! -f "$report" ] || [ ! "$report" -nt "$marker" ]; then
    echo "::error::$class ($suffix) : rapport absent (classe non exécutée)"
    guard=1
    continue
  fi
  head="$(grep -m1 '<testsuite ' "$report" || true)"
  cases="$(grep -c '<testcase ' "$report" || true)"
  min="$(minimum "$class")"
  problem=""
  grep -qE ' tests="[1-9][0-9]*"' <<< "$head" || problem="aucun test exécuté"
  grep -q ' skipped="0"' <<< "$head" || problem="tests ignorés"
  grep -q ' failures="0"' <<< "$head" || problem="tests en échec"
  grep -q ' errors="0"' <<< "$head" || problem="tests en erreur"
  [ "$cases" -ge "$min" ] || problem="$cases cas exécutés, minimum $min"
  if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    echo "- $class ($suffix) : $cases cas, ${problem:-ok}" >> "$GITHUB_STEP_SUMMARY"
  fi
  if [ -n "$problem" ]; then
    echo "::error::$class ($suffix) : $problem"
    guard=1
  else
    echo "$class ($suffix) : $cases cas exécutés, aucun ignoré."
  fi
done

if [ "$status" -ne 0 ]; then exit "$status"; fi
exit "$guard"
