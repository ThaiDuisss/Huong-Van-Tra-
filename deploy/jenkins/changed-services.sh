#!/usr/bin/env bash
# In ra cac service compose can build lai giua hai commit, theo thu tu cua ALL_SERVICES.
#
#   ALL_SERVICES="$(docker compose -f deploy/docker-compose.prod.yml config --services)" \
#     deploy/jenkins/changed-services.sh <base-commit> [head]
#
# - base rong hoac khong co trong repo -> in tat ca (lan deploy dau, hoac history bi rewrite).
# - pom.xml, common/, deploy/Dockerfile -> moi service Java (cung chung stage Maven).
# - services/<X>/, infra/<X>/ -> service compose ten lower(X), neu compose co khai.
#   Vi du Organization-Service, Delivery-service, infra/debezium khong deploy nen bi bo qua.
# - web-app/ -> pos-web.
# Doi deploy/docker-compose.prod.yml KHONG nam o day: Jenkinsfile tu xu ly (up -d ca stack,
# compose chi tao lai container co cau hinh doi).
set -euo pipefail

base=${1:-}
head=${2:-HEAD}
: "${ALL_SERVICES:?ALL_SERVICES chua dat}"
all=$(echo $ALL_SERVICES)   # gom xuong dong thanh dau cach

# Service khong build tu deploy/Dockerfile (khong dung Maven).
non_java=" recommendation-service pos-web "
java=""
for s in $all; do
  [[ $non_java == *" $s "* ]] || java="$java $s"
done

if [[ -z $base ]] || ! git cat-file -e "${base}^{commit}" 2>/dev/null; then
  echo "$all"
  exit 0
fi

picked=" "
add() {
  local s
  for s in "$@"; do
    [[ " $all " == *" $s "* ]] && picked="$picked$s "
  done
  return 0
}

while IFS= read -r f; do
  case $f in
    pom.xml | common/* | deploy/Dockerfile) add $java ;;
    services/*/* | infra/*/*)
      d=${f#*/}
      d=${d%%/*}
      add "$(echo "$d" | tr '[:upper:]' '[:lower:]')"
      ;;
    web-app/*) add pos-web ;;
  esac
done < <(git diff --name-only "$base" "$head")

out=""
for s in $all; do
  [[ $picked == *" $s "* ]] && out="$out $s"
done
echo "${out# }"
