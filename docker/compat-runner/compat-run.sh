#!/usr/bin/env bash
# Exécute des tests « compat » d'attachment-service dans le conteneur docker/compat-runner, attaché au
# réseau « backend » du projet compose, Maven hors ligne (docs/ci/requests/backend.md AT3, AT9.2).
#
#   compat-run.sh <suffixe du rapport> <pilote s3|local> <liste -Dtest> [-Dprop=… …]
#
# <liste> est passée telle quelle à -Dtest : « A,B,C » ou « A#m1+m2,B ».
# Variables : PROJECT, RUNNER_IMAGE, ATTACHMENT_CI_S3_BUCKET, _REGION, _PREFIX, GITHUB_WORKSPACE ;
# facultatives : MAVEN_ARGS, MAVEN_MIRROR_URL, MVNW_REPOURL, GITHUB_STEP_SUMMARY.
#
# Garde « tests réellement exécutés », pour CHAQUE classe de la liste : rapport écrit par CETTE
# exécution, au moins un test, aucun ignoré, aucun échec, aucune erreur, et le nombre minimal de cas
# (un corpus vidé ne doit pas passer).
set -euo pipefail

# Ces tests écrivent et le script donne l'accord « pile jetable » : jamais sur la pile de travail.
if [ "${PROJECT:?}" = taskora ]; then
  echo "::error::PROJECT=taskora refusé : les tests compat exigent une pile jetable"
  exit 1
fi

suffix="$1"
driver="$2"
list="$3"
shift 3

reports=services/attachment-service/target/surefire-reports

vols=()
if [ "$driver" = local ]; then vols=(-v "${PROJECT}_uploads:/srv/uploads"); fi
# Même contexte de dépôt que le préchauffage (Maven 3.9+ refuse hors ligne un artefact venu d'un
# dépôt « central-mirror » absent du contexte courant) : miroir, réglages (chemin du conteneur,
# le workspace y est monté en /w) et URL du wrapper (clé du répertoire wrapper/dists).
menv=()
if [ -n "${MAVEN_ARGS:-}" ]; then menv+=(-e "MAVEN_ARGS=${MAVEN_ARGS//$GITHUB_WORKSPACE//w}"); fi
if [ -n "${MAVEN_MIRROR_URL:-}" ]; then menv+=(-e "MAVEN_MIRROR_URL=$MAVEN_MIRROR_URL"); fi
if [ -n "${MVNW_REPOURL:-}" ]; then menv+=(-e "MVNW_REPOURL=$MVNW_REPOURL"); fi

marker="$(mktemp)"
trap 'rm -f "$marker"' EXIT

# T4 : secrets internes éphémères du job, transmis PAR NOM (aucune valeur en argument), aux seules passes
# de T4 (les endpoints de stockage sont appelés par les tests eux-mêmes).
senv=()
if [[ "$list" == *T4* || "$list" == *ReleaseCrossReplay* ]]; then
  senv=(-e INTERNAL_SECRET_BOARD_TO_ATTACHMENT -e INTERNAL_SECRET_BOARD_TO_SYMFONY)
fi

# Identifiants S3 des tests : FACTICES (l'émulateur ne contrôle pas les signatures).
status=0
docker run --rm --network "${PROJECT}_backend" \
  -v /var/run/docker.sock:/var/run/docker.sock \
  -v "$GITHUB_WORKSPACE":/w -w /w/services -v "$HOME/.m2":/root/.m2 \
  ${vols[@]+"${vols[@]}"} ${menv[@]+"${menv[@]}"} ${senv[@]+"${senv[@]}"} \
  -e AWS_ACCESS_KEY_ID=compat-test-access-key-factice -e AWS_SECRET_ACCESS_KEY=compat-test-secret-key-factice \
  "$RUNNER_IMAGE" ./mvnw -B -ntp -o -pl attachment-service verify -Pcompat -DskipITs \
  "-Dtest=$list" "-Dsurefire.reportNameSuffix=$suffix" \
  -Dcompat.symfony.url=http://api:80 -Dcompat.web.url=http://web:80 \
  -Dcompat.claim.url=http://web:8088 -Dcompat.attachment.url=http://attachment:8080 \
  "-Dcompat.storage.driver=$driver" -Dcompat.s3.endpoint=http://s3:9090 \
  "-Dcompat.s3.bucket=$ATTACHMENT_CI_S3_BUCKET" "-Dcompat.s3.region=$ATTACHMENT_CI_S3_REGION" \
  "-Dcompat.s3.prefix=$ATTACHMENT_CI_S3_PREFIX" -Dcompat.local.dir=/srv/uploads \
  -Dcompat.local.container.dir=/app/public/uploads "-Dcompat.compose.project=$PROJECT" \
  -Dcompat.disposable.stack=true "$@" || status=$?

# Nombre minimal de <testcase> d'un élément de la liste (AT9.3, colonne « min »).
minimum() {
  local element="$1" class="${1%%#*}" methods
  if [[ "$element" == *'#'* ]]; then
    methods="${element#*#}"
    methods="${methods//[^+]/}"
    echo $((${#methods} + 1))
    return
  fi
  case "$class" in
    T1MirrorCompatibilityTest) echo 37 ;; # 36 cas comparés + identifierDivergence
    T1WebPathCompatTest) echo 70 ;;       # chemins /uploads/ de t0-route-match.json
    AttachmentRoutingCompatTest) echo 3 ;;
    AttachmentRoutingT1CompatTest) echo 2 ;;
    T2MirrorCompatibilityTest) echo 63 ;;   # 24 envois + 22 refus + 12 renommages + 5 cas simples
    T2RollbackInteropCompatTest) echo 4 ;;
    AttachmentRoutingT2CompatTest) echo 3 ;; # dont bodyLimits (tag volume : 104 et 106 Mio)
    T3MirrorCompatibilityTest) echo 18 ;;   # 4 conversions, 4 types refusés, refus, 5 méthodes, 3 DV-12, panne
    T3RollbackInteropCompatTest) echo 2 ;;
    AttachmentRoutingT3CompatTest) echo 3 ;;
    T4MirrorCompatibilityTest) echo 72 ;;     # 28 inspect et refus, 24 release, 20 miniature
    ReleaseCrossReplayCompatTest) echo 7 ;;
    AttachmentRoutingT4CompatTest) echo 6 ;;  # 3 parcours de board + 3 contrôles de routage
    *) echo 1 ;;
  esac
}

# La garde s'exécute même si Maven a échoué : elle nomme les classes en cause.
guard=0
IFS=',' read -r -a elements <<< "$list"
for element in "${elements[@]}"; do
  class="${element%%#*}"
  report="$reports/TEST-com.taskora.attachment.compat.$class-$suffix.xml"
  if [ ! -f "$report" ] || [ ! "$report" -nt "$marker" ]; then
    echo "::error::$class ($suffix) : rapport absent"
    guard=1
    continue
  fi
  head="$(grep -m1 '<testsuite ' "$report" || true)"
  cases="$(grep -c '<testcase ' "$report" || true)"
  tests="$(sed -n 's/.* tests="\([0-9]*\)".*/\1/p' <<< "$head")"
  time="$(sed -n 's/.* time="\([0-9.,]*\)".*/\1/p' <<< "$head")"
  min="$(minimum "$element")"
  problem=""
  grep -qE ' tests="[1-9][0-9]*"' <<< "$head" || problem="aucun test exécuté"
  grep -q ' skipped="0"' <<< "$head" || problem="tests ignorés"
  grep -q ' failures="0"' <<< "$head" || problem="tests en échec"
  grep -q ' errors="0"' <<< "$head" || problem="tests en erreur"
  [ "$cases" -ge "$min" ] || problem="$cases cas exécutés, minimum $min"
  if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    echo "| $class | $suffix | ${tests:-0} | ${time:-?} s | ${problem:-ok} |" >> "$GITHUB_STEP_SUMMARY"
  fi
  if [ -n "$problem" ]; then
    echo "::error::$class ($suffix) : $problem"
    guard=1
  else
    echo "$class ($suffix, pilote $driver) : $cases cas exécutés, aucun ignoré."
  fi
done

if [ "$status" -ne 0 ]; then exit "$status"; fi
exit "$guard"
