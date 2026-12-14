#!/usr/bin/env bash
# Chay TREN box 1. Jenkins (tren Mac) gui file nay qua stdin cua ssh:
#
#   ssh ubuntu@<box1> "COMMIT=<sha> BASE=<sha> SERVICES='' ROLLBACK=false bash -s" < deploy/jenkins/deploy-box1.sh
#
# Vi sao build tren box 1 ma khong build tren Mac: Mac Apple Silicon ra image arm64, box 1
# la amd64. Build gia lap amd64 tren Mac thi Maven rat cham, va phai day ~GB image len.
#
# Bien:
#   COMMIT    commit can deploy (phai nam tren nhanh dang checkout o ~/HVTra, fast-forward)
#   BASE      commit da deploy truoc do; rong = doc moc ~/.hvtra/last-deployed-commit
#   SERVICES  rong = tu tinh theo diff; "all"; hoac danh sach service compose
#   ROLLBACK  true = dua SERVICES ve image :previous, khong build, khong doi code
set -euo pipefail

APP_DIR=${APP_DIR:-$HOME/HVTra}
STATE=$HOME/.hvtra/last-deployed-commit
SERVICES=${SERVICES:-}
ROLLBACK=${ROLLBACK:-false}
export COMPOSE_FILE=docker-compose.prod.yml

cd "$APP_DIR"
mkdir -p "$(dirname "$STATE")"
prev_head=$(git rev-parse HEAD)
BASE=${BASE:-$(cat "$STATE" 2>/dev/null || echo "$prev_head")}

compose() { (cd deploy && docker compose "$@"); }

if [[ $ROLLBACK != true ]]; then
  : "${COMMIT:?COMMIT chua dat}"
  branch=$(git branch --show-current)
  git fetch -q origin "$branch"
  # Chi fast-forward: neu ~/HVTra co commit/sua tay khong co tren origin thi dung lai,
  # khong ghi de.
  git merge -q --ff-only "$COMMIT"
  echo ">> ~/HVTra: $prev_head -> $(git rev-parse HEAD) ($branch)"
fi

ALL_SERVICES=$(compose config --services | tr '\n' ' ')
export ALL_SERVICES

if [[ $SERVICES == all ]]; then
  targets=$ALL_SERVICES
elif [[ -n $SERVICES ]]; then
  for s in $SERVICES; do
    [[ " $ALL_SERVICES " == *" $s "* ]] || { echo "Service khong co trong compose: $s" >&2; exit 2; }
  done
  targets=$SERVICES
elif [[ $ROLLBACK == true ]]; then
  echo "ROLLBACK can SERVICES" >&2; exit 2
else
  targets=$(deploy/jenkins/changed-services.sh "$BASE" HEAD)
fi
targets=$(echo $targets)

compose_changed=false
if [[ $ROLLBACK != true && -z $SERVICES ]] && git cat-file -e "${BASE}^{commit}" 2>/dev/null \
   && ! git diff --quiet "$BASE" HEAD -- deploy/docker-compose.prod.yml; then
  compose_changed=true
fi
echo ">> base=$BASE service=[${targets:-khong}] compose_doi=$compose_changed rollback=$ROLLBACK"

on_fail() {
  echo "!! Deploy loi. Trang thai:"
  compose ps -a || true
  for s in $targets; do
    echo "===== $s (100 dong log cuoi) ====="
    compose logs --no-color --tail 100 "$s" || true
  done
}
trap on_fail ERR

if [[ $ROLLBACK == true ]]; then
  for s in $targets; do
    # `config --images <s>` in ca image cua service phu thuoc, nen doc thang khoa image.
    repo=$(compose config --format json | python3 -c 'import json,sys; print(json.load(sys.stdin)["services"][sys.argv[1]]["image"])' "$s" | cut -d: -f1)
    docker image inspect "$repo:previous" >/dev/null 2>&1 || { echo "Khong co $repo:previous" >&2; exit 1; }
    docker tag "$repo:previous" "$repo:latest"
  done
elif [[ -n $targets ]]; then
  # :previous = image cua container DANG CHAY (khong lay :latest: co the la ban build hong).
  for s in $targets; do
    cid=$(compose ps -q "$s" | head -1)
    [[ -n $cid ]] || continue
    repo=$(docker inspect --format '{{.Config.Image}}' "$cid" | cut -d: -f1)
    docker tag "$(docker inspect --format '{{.Image}}' "$cid")" "$repo:previous"
  done
  compose build $targets
fi

if [[ $compose_changed == true ]]; then
  compose up -d --no-build --wait --wait-timeout 600
elif [[ -n $targets ]]; then
  compose up -d --no-build --wait --wait-timeout 600 $targets
else
  echo ">> Khong co service nao can deploy."
fi
trap - ERR

# ROLLBACK khong doi moc: lan sau van diff tu ban da deploy.
[[ $ROLLBACK == true ]] || git rev-parse HEAD > "$STATE"

# Disk box 1 chi 27G: don image treo, giu build cache Maven/pnpm toi da 6GB.
docker image prune -f >/dev/null || true
docker builder prune -f --max-used-space 6gb >/dev/null || true
echo ">> Xong. Disk: $(df -h / | tail -1 | awk '{print $4" con trong"}')"
