#!/usr/bin/env bash
# End-to-end smoke test against a running stack (docker compose up -d):
# register -> login -> upload -> poll -> download -> verify output dimensions (= input * scale) and content.
#
# Usage: scripts/e2e_smoke.sh [image] [scale]
#   env: BASE_URL (default http://localhost:8080), TIMEOUT (default 180s),
#        MODEL_ID (explicit method, e.g. lanczos-x2; default: automatic routing),
#        OUTPUT_FORMAT (png|jpeg, default png),
#        TOKEN (reuse an access token; the gateway rate-limits logins to 5/min per IP)
set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:8080}"
IMAGE="${1:-$(cd "$(dirname "$0")/.." && pwd)/samples/checkerboard.png}"
SCALE="${2:-2}"
TIMEOUT="${TIMEOUT:-180}"
MODEL_ID="${MODEL_ID:-}"
OUTPUT_FORMAT="${OUTPUT_FORMAT:-png}"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

command -v curl >/dev/null || { echo "curl is required" >&2; exit 2; }
command -v python3 >/dev/null || { echo "python3 is required" >&2; exit 2; }
python3 -c "import PIL" 2>/dev/null || { echo "Pillow is required: pip install pillow" >&2; exit 2; }
[ -f "$IMAGE" ] || { echo "image not found: $IMAGE" >&2; exit 2; }

fail() { echo "FAIL: $*" >&2; exit 1; }
json() { python3 -c 'import json,sys; d=json.load(sys.stdin); print(d.get(sys.argv[1],""))' "$1"; }

if [ -z "${TOKEN:-}" ]; then
  USER_NAME="smoke_$(date +%s)_$RANDOM"
  PASS="Sm0ke-Passw0rd!"

  echo "== register ($USER_NAME)"
  code=$(curl -s -o "$OUT/reg.json" -w '%{http_code}' -X POST "$BASE_URL/api/v1/auth/register" \
    -H 'Content-Type: application/json' \
    -d "{\"username\":\"$USER_NAME\",\"password\":\"$PASS\",\"email\":\"$USER_NAME@example.com\"}")
  [ "$code" = 201 ] || fail "register returned $code: $(cat "$OUT/reg.json")"

  echo "== login"
  code=$(curl -s -o "$OUT/login.json" -w '%{http_code}' -X POST "$BASE_URL/api/v1/auth/login" \
    -H 'Content-Type: application/json' -d "{\"username\":\"$USER_NAME\",\"password\":\"$PASS\"}")
  [ "$code" = 200 ] || fail "login returned $code: $(cat "$OUT/login.json")"
  TOKEN=$(json access_token < "$OUT/login.json")
  [ -n "$TOKEN" ] || fail "no access_token in login response"
fi
AUTH="Authorization: Bearer $TOKEN"

EXTRA=()
[ -n "$MODEL_ID" ] && EXTRA+=(-F "modelId=$MODEL_ID")
[ "$OUTPUT_FORMAT" != png ] && EXTRA+=(-F "outputFormat=$OUTPUT_FORMAT")
echo "== upload $(basename "$IMAGE") x$SCALE ${MODEL_ID:+model=$MODEL_ID} format=$OUTPUT_FORMAT"
code=$(curl -s -o "$OUT/task.json" -w '%{http_code}' -X POST "$BASE_URL/api/v1/tasks" -H "$AUTH" \
  -F "file=@$IMAGE" -F "scaleFactor=$SCALE" "${EXTRA[@]}")
case "$code" in 200|201|202) ;; *) fail "upload returned $code: $(cat "$OUT/task.json")" ;; esac
TASK_ID=$(json taskId < "$OUT/task.json")
[ -n "$TASK_ID" ] || fail "no taskId in response: $(cat "$OUT/task.json")"

echo "== poll task $TASK_ID"
deadline=$(( $(date +%s) + TIMEOUT ))
status=""
while :; do
  curl -s -f "$BASE_URL/api/v1/tasks/$TASK_ID" -H "$AUTH" -o "$OUT/status.json" || fail "status request failed"
  status=$(json status < "$OUT/status.json")
  echo "   status=$status"
  case "$status" in
    COMPLETED) break ;;
    FAILED) fail "task failed: $(cat "$OUT/status.json")" ;;
  esac
  [ "$(date +%s)" -lt "$deadline" ] || fail "timeout after ${TIMEOUT}s (last status: $status)"
  sleep 2
done

echo "== download"
code=$(curl -s -o "$OUT/result.bin" -w '%{http_code}' "$BASE_URL/api/v1/tasks/$TASK_ID/download" -H "$AUTH")
[ "$code" = 200 ] || fail "download returned $code"

echo "== verify output"
curl -s -f "$BASE_URL/api/v1/tasks/$TASK_ID" -H "$AUTH" -o "$OUT/final.json"
python3 - "$IMAGE" "$OUT/result.bin" "$SCALE" "$OUTPUT_FORMAT" "$MODEL_ID" "$OUT/final.json" <<'PY'
import json, sys
from PIL import Image

src, out, scale, fmt, model, final = sys.argv[1], sys.argv[2], int(sys.argv[3]), sys.argv[4], sys.argv[5], sys.argv[6]
a = Image.open(src)
b = Image.open(out)
expected_format = "JPEG" if fmt == "jpeg" else "PNG"
if b.format != expected_format:
    raise SystemExit(f"FAIL: expected a {expected_format} result, got {b.format}")
if b.size != (a.size[0] * scale, a.size[1] * scale):
    raise SystemExit(f"FAIL: expected {a.size[0]*scale}x{a.size[1]*scale}, got {b.size[0]}x{b.size[1]}")
rgb = b.convert("RGB")
if all(lo == hi for lo, hi in rgb.getextrema()):
    raise SystemExit("FAIL: output image is flat (single colour)")
if all(hi - lo < 16 for lo, hi in rgb.getextrema()):
    raise SystemExit("FAIL: output image has almost no contrast")
info = json.load(open(final))
if model and info.get("processedModelId") != model:
    raise SystemExit(f"FAIL: processed by {info.get('processedModelId')}, expected {model}")
print(f"OK: {a.size[0]}x{a.size[1]} -> {b.size[0]}x{b.size[1]} {b.format}, model {info.get('processedModelId')}, "
      f"{info.get('processingMs')} ms, strategy {info.get('routingStrategy')}")
PY
echo "SMOKE TEST PASSED"
