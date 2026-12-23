#!/usr/bin/env bash
# Exécute des tests « compat » de notification-service dans le conteneur docker/compat-runner, attaché au
# réseau « backend » du projet compose, Maven hors ligne, sans socket Docker
# (docs/ci/requests/notification-t1.md NT1-T1).
#
#   notification-run.sh <suffixe du rapport> <liste -Dtest> [options Maven supplémentaires, ex. -Dcompat.vapid=on]
#
# <liste> est passée telle quelle à -Dtest : « A,B,C » ou « A#m1+m2,B ».
# Variables : PROJECT, RUNNER_IMAGE, DB_ROOT_PASSWORD (secret éphémère de la pile jetable, transmis par
# l'environnement : jamais sur la ligne de commande), GITHUB_WORKSPACE ; facultatives : MAVEN_ARGS,
# MAVEN_MIRROR_URL, MVNW_REPOURL, GITHUB_STEP_SUMMARY.
#
# Garde « tests réellement exécutés », pour CHAQUE classe de la liste : rapport écrit par CETTE
# exécution, au moins un test, aucun ignoré, aucun échec, aucune erreur, et le nombre minimal de cas.
set -euo pipefail

# Ces tests écrivent et le script donne l'accord « pile jetable » : jamais sur la pile de travail.
if [ "${PROJECT:?}" = taskora ]; then
  echo "::error::PROJECT=taskora refusé : les tests compat exigent une pile jetable"
  exit 1
fi

suffix="$1"
list="$2"
shift 2
extra=("$@")
reports=services/notification-service/target/surefire-reports

menv=()
if [ -n "${MAVEN_ARGS:-}" ]; then menv+=(-e "MAVEN_ARGS=${MAVEN_ARGS//$GITHUB_WORKSPACE//w}"); fi
if [ -n "${MAVEN_MIRROR_URL:-}" ]; then menv+=(-e "MAVEN_MIRROR_URL=$MAVEN_MIRROR_URL"); fi
if [ -n "${MVNW_REPOURL:-}" ]; then menv+=(-e "MVNW_REPOURL=$MVNW_REPOURL"); fi

marker="$(mktemp)"
trap 'rm -f "$marker"' EXIT

status=0
COMPAT_DB_ROOT_PASSWORD="${DB_ROOT_PASSWORD:?}" docker run --rm --network "${PROJECT}_backend" \
  -v "$GITHUB_WORKSPACE":/w -w /w/services -v "$HOME/.m2":/root/.m2 ${menv[@]+"${menv[@]}"} \
  -e COMPAT_DB_ROOT_PASSWORD -e INTERNAL_SECRET_BOARD_TO_NOTIFICATION \
  "$RUNNER_IMAGE" ./mvnw -B -ntp -o -pl notification-service verify -Pcompat -DskipITs \
  "-Dtest=$list" -Dsurefire.failIfNoSpecifiedTests=false "-Dsurefire.reportNameSuffix=$suffix" ${extra[@]+"${extra[@]}"} \
  -Dcompat.symfony.url=http://api:80 -Dcompat.web.url=http://web:80 \
  -Dcompat.claim.url=http://web:8088 -Dcompat.notification.url=http://notification:8080 \
  -Dcompat.db.url=jdbc:mariadb://database:3306/taskora -Dcompat.db.user=root \
  -Dcompat.disposable.stack=true || status=$?

# Nombre minimal de <testcase> d'un élément de la liste.
minimum() {
  local element="$1" class="${1%%#*}" methods
  if [[ "$element" == *'#'* ]]; then
    methods="${element#*#}"
    methods="${methods//[^+]/}"
    echo $((${#methods} + 1))
    return
  fi
  case "$class" in
    T1MirrorCompatibilityTest) echo 40 ;;
    NotificationRoutingT1CompatTest) echo 10 ;;
    MirrorScopeTest) echo 5 ;;
    CrossWritersCompatTest) echo 3 ;;
    NotificationRoutingCompatTest) echo 4 ;;
    T2MirrorCompatibilityTest) echo 40 ;;
    NotificationRoutingT2CompatTest) echo 8 ;;
    T3MirrorCompatibilityTest) echo 40 ;;
    NotificationRoutingT3CompatTest) echo 8 ;;
    *) echo 1 ;;
  esac
}

# La garde s'exécute même si Maven a échoué : elle nomme les classes en cause.
guard=0
IFS=',' read -r -a elements <<< "$list"
for element in "${elements[@]}"; do
  class="${element%%#*}"
  report="$reports/TEST-com.taskora.notification.compat.$class-$suffix.xml"
  if [ ! -f "$report" ] || [ ! "$report" -nt "$marker" ]; then
    echo "::error::$class ($suffix) : rapport absent"
    guard=1
    continue
  fi
  head="$(grep -m1 '<testsuite ' "$report" || true)"
  cases="$(grep -c '<testcase ' "$report" || true)"
  min="$(minimum "$element")"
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
