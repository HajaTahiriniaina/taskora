#!/usr/bin/env bash
# Exécute des tests « compat » d'import-service dans le conteneur docker/compat-runner, attaché au réseau
# « backend » du projet compose, Maven hors ligne, sans socket Docker (docs/ci/requests/import-t1.md IT1-5).
#
#   import-run.sh <suffixe du rapport> <classe1,classe2…> [options Maven supplémentaires]
#
# Propriétés transmises aux tests : compat.symfony.url, compat.web.url, compat.claim.url,
# compat.import.url, compat.board.direct.url, compat.db.url, compat.db.user et compat.disposable.stack
# (accord exigé par CompatTarget) ; mot de passe dans COMPAT_DB_ROOT_PASSWORD (variable d'environnement,
# jamais sur la ligne de commande). Le projet « taskora » est refusé avant tout lancement.
# Variables : PROJECT, RUNNER_IMAGE, DB_ROOT_PASSWORD (secret éphémère de la pile jetable),
# GITHUB_WORKSPACE ; facultatives : MAVEN_ARGS, MAVEN_MIRROR_URL, MVNW_REPOURL, GITHUB_STEP_SUMMARY.
#
# Garde « tests réellement exécutés », pour CHAQUE classe de la liste : rapport écrit par CETTE
# exécution, au moins un test, aucun ignoré, aucun échec, aucune erreur. Une classe absente du dépôt
# laisse donc la passe en échec.
set -euo pipefail

if [ "${PROJECT:-}" = taskora ]; then
  echo "::error::PROJECT=taskora refusé : les tests compat écrivent, ils exigent une pile jetable." >&2
  exit 1
fi

suffix="$1"
list="$2"
shift 2
extra=("$@")
reports=services/import-service/target/surefire-reports

menv=()
if [ -n "${MAVEN_ARGS:-}" ]; then menv+=(-e "MAVEN_ARGS=${MAVEN_ARGS//$GITHUB_WORKSPACE//w}"); fi
if [ -n "${MAVEN_MIRROR_URL:-}" ]; then menv+=(-e "MAVEN_MIRROR_URL=$MAVEN_MIRROR_URL"); fi
if [ -n "${MVNW_REPOURL:-}" ]; then menv+=(-e "MVNW_REPOURL=$MVNW_REPOURL"); fi

marker="$(mktemp)"
trap 'rm -f "$marker"' EXIT

status=0
COMPAT_DB_ROOT_PASSWORD="${DB_ROOT_PASSWORD:?}" docker run --rm --network "${PROJECT:?}_backend" \
  -v "${GITHUB_WORKSPACE:?}":/w -w /w/services -v "$HOME/.m2":/root/.m2 ${menv[@]+"${menv[@]}"} \
  -e COMPAT_DB_ROOT_PASSWORD \
  "${RUNNER_IMAGE:?}" ./mvnw -B -ntp -o -pl import-service verify -Pcompat -DskipITs \
  "-Dtest=$list" -Dsurefire.failIfNoSpecifiedTests=false "-Dsurefire.reportNameSuffix=$suffix" ${extra[@]+"${extra[@]}"} \
  -Dcompat.symfony.url=http://api:80 -Dcompat.web.url=http://web:80 \
  -Dcompat.claim.url=http://web:8088 -Dcompat.import.url=http://import:8080 \
  -Dcompat.board.direct.url=http://board:8080 \
  -Dcompat.db.url=jdbc:mariadb://database:3306/taskora -Dcompat.db.user=root \
  -Dcompat.disposable.stack=true || status=$?

# La garde s'exécute même si Maven a échoué : elle nomme les classes en cause.
guard=0
IFS=',' read -r -a classes <<< "$list"
for class in "${classes[@]}"; do
  report="$reports/TEST-com.taskora.imports.compat.$class-$suffix.xml"
  if [ ! -f "$report" ] || [ ! "$report" -nt "$marker" ]; then
    echo "::error::$class ($suffix) : rapport absent (classe non écrite ou non exécutée)"
    guard=1
    continue
  fi
  head="$(grep -m1 '<testsuite ' "$report" || true)"
  cases="$(grep -c '<testcase ' "$report" || true)"
  problem=""
  grep -qE ' tests="[1-9][0-9]*"' <<< "$head" || problem="aucun test exécuté"
  grep -q ' skipped="0"' <<< "$head" || problem="tests ignorés"
  grep -q ' failures="0"' <<< "$head" || problem="tests en échec"
  grep -q ' errors="0"' <<< "$head" || problem="tests en erreur"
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
