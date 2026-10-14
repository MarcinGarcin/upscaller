#!/bin/bash
set -e

RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
CYAN='\033[0;36m'
NC='\033[0m'

BASE_URL="${BASE_URL:-http://localhost:8080}"
TEST_IMAGE="${1:-$(dirname "$0")/../samples/checkerboard.png}"
SCALE_FACTOR="${2:-2}"
OUTPUT_DIR="${3:-./upscaled_results}"
POLL_INTERVAL=1
MAX_WAIT_SECONDS=120

log_info() {
    echo -e "${BLUE}[INFO]${NC} $1"
}

log_success() {
    echo -e "${GREEN}[✓]${NC} $1"
}

log_warning() {
    echo -e "${YELLOW}[!]${NC} $1"
}

log_error() {
    echo -e "${RED}[✗]${NC} $1"
}

log_phase() {
    echo ""
    echo -e "${CYAN}==============================================${NC}"
    echo -e "${CYAN}$1${NC}"
    echo -e "${CYAN}==============================================${NC}"
    echo ""
}

get_image_dimensions() {
    local img="$1"
    if command -v identify >/dev/null 2>&1; then
        identify -format "%wx%h" "$img" 2>/dev/null || echo "N/A"
    elif command -v sips >/dev/null 2>&1; then
        local w h
        w=$(sips -g pixelWidth "$img" 2>/dev/null | awk '/pixelWidth/ {print $2}')
        h=$(sips -g pixelHeight "$img" 2>/dev/null | awk '/pixelHeight/ {print $2}')
        if [ -n "$w" ] && [ -n "$h" ]; then
            echo "${w}x${h}"
        else
            echo "N/A"
        fi
    elif command -v file >/dev/null 2>&1; then
        file -b "$img" | grep -oE '[0-9]+ *x *[0-9]+' | tr -d ' ' || echo "N/A"
    else
        echo "N/A"
    fi
}

open_image_viewer() {
    local target="$1"
    if [ "$(uname)" = "Darwin" ]; then
        open "$target" 2>/dev/null && return 0
    fi

    if [ -n "$DISPLAY" ] || [ -n "$WAYLAND_DISPLAY" ]; then
        for viewer in xdg-open eog feh display viewnior gwenview; do
            if command -v "$viewer" >/dev/null 2>&1; then
                "$viewer" "$target" >/dev/null 2>&1 &
                return 0
            fi
        done
    fi

    if command -v chafa >/dev/null 2>&1; then
        log_info "Terminal image preview (chafa):"
        chafa "$target"
        return 0
    elif command -v timg >/dev/null 2>&1; then
        log_info "Terminal image preview (timg):"
        timg "$target"
        return 0
    fi

    return 1
}

if [ ! -f "$TEST_IMAGE" ]; then
    log_error "Source image '$TEST_IMAGE' does not exist."
    exit 1
fi

mkdir -p "$OUTPUT_DIR"

log_phase "SETUP & AUTHENTICATION"

ORIG_DIMS=$(get_image_dimensions "$TEST_IMAGE")
ORIG_SIZE=$(stat -f%z "$TEST_IMAGE" 2>/dev/null || stat -c%s "$TEST_IMAGE" 2>/dev/null || echo "Unknown")
log_info "Input image: $TEST_IMAGE (Dimensions: $ORIG_DIMS, Size: ${ORIG_SIZE} bytes)"
log_info "Requested Scale Factor: ${SCALE_FACTOR}x"

TEST_USER="testuser_$RANDOM_$$"
log_info "Registering test user '$TEST_USER'..."

REGISTER_RESPONSE=$(curl -s -w "\n%{http_code}" -X POST "$BASE_URL/api/v1/auth/register" \
    -H "Content-Type: application/json" \
    -d "{\"username\": \"$TEST_USER\", \"password\": \"TestPassword123!\", \"email\": \"$TEST_USER@example.com\"}")

REG_CODE=$(echo "$REGISTER_RESPONSE" | tail -n1)
REG_BODY=$(echo "$REGISTER_RESPONSE" | sed '$d')

if [ "$REG_CODE" != "200" ] && [ "$REG_CODE" != "201" ]; then
    log_warning "Registration status HTTP $REG_CODE ($REG_BODY), attempting direct login..."
fi

LOGIN_RESPONSE=$(curl -s -w "\n%{http_code}" -X POST "$BASE_URL/api/v1/auth/login" \
    -H "Content-Type: application/json" \
    -d "{\"username\": \"$TEST_USER\", \"password\": \"TestPassword123!\"}")

LOGIN_CODE=$(echo "$LOGIN_RESPONSE" | tail -n1)
LOGIN_BODY=$(echo "$LOGIN_RESPONSE" | sed '$d')

if [ "$LOGIN_CODE" != "200" ]; then
    log_error "Login failed with HTTP $LOGIN_CODE: $LOGIN_BODY"
    exit 1
fi

JWT_TOKEN=$(echo "$LOGIN_BODY" | jq -r '.access_token // .token // empty')
if [ -z "$JWT_TOKEN" ]; then
    log_error "Failed to parse JWT token from response: $LOGIN_BODY"
    exit 1
fi
log_success "Authenticated successfully."

log_phase "UPLOADING IMAGE FOR UPSCALING"

UPLOAD_RESPONSE=$(curl -s -w "\n%{http_code}" -X POST "$BASE_URL/api/v1/tasks" \
    -H "Authorization: Bearer $JWT_TOKEN" \
    -F "file=@$TEST_IMAGE" \
    -F "scaleFactor=$SCALE_FACTOR")

UPLOAD_CODE=$(echo "$UPLOAD_RESPONSE" | tail -n1)
UPLOAD_BODY=$(echo "$UPLOAD_RESPONSE" | sed '$d')

if [ "$UPLOAD_CODE" != "200" ] && [ "$UPLOAD_CODE" != "201" ] && [ "$UPLOAD_CODE" != "202" ]; then
    log_error "Task creation failed with HTTP $UPLOAD_CODE: $UPLOAD_BODY"
    exit 1
fi

TASK_ID=$(echo "$UPLOAD_BODY" | jq -r '.taskId // .id // empty')
if [ -z "$TASK_ID" ]; then
    log_error "Could not retrieve taskId from upload response: $UPLOAD_BODY"
    exit 1
fi
log_success "Task submitted successfully. Task ID: $TASK_ID"

log_phase "POLLING INFERENCE STATUS"

START_TIME=$(date +%s)
STATUS=""

while true; do
    TASK_DATA=$(curl -s "$BASE_URL/api/v1/tasks/$TASK_ID" -H "Authorization: Bearer $JWT_TOKEN")
    STATUS=$(echo "$TASK_DATA" | jq -r '.status // empty')
    ELAPSED=$(( $(date +%s) - START_TIME ))

    printf "\r${BLUE}[INFO]${NC} Waiting for upscaler... Status: %-12s (Elapsed: %ds)" "$STATUS" "$ELAPSED"

    if [[ "$STATUS" == "COMPLETED" || "$STATUS" == "DONE" || "$STATUS" == "SUCCESS" ]]; then
        echo ""
        log_success "Inference completed in ${ELAPSED}s!"
        break
    elif [[ "$STATUS" == "FAILED" || "$STATUS" == "ERROR" ]]; then
        echo ""
        log_error "Task execution failed. Server response: $TASK_DATA"
        exit 1
    elif [ $ELAPSED -ge $MAX_WAIT_SECONDS ]; then
        echo ""
        log_error "Timed out after ${MAX_WAIT_SECONDS}s waiting for task $TASK_ID."
        exit 1
    fi

    sleep $POLL_INTERVAL
done

log_phase "DOWNLOADING RESULT"

EXTENSION="${TEST_IMAGE##*.}"
FILENAME_BASE=$(basename "$TEST_IMAGE" ".$EXTENSION")
OUTPUT_FILE="$OUTPUT_DIR/${FILENAME_BASE}_upscaled_${SCALE_FACTOR}x.${EXTENSION}"

DOWNLOAD_CODE=$(curl -s -w "%{http_code}" -o "$OUTPUT_FILE" \
    "$BASE_URL/api/v1/tasks/$TASK_ID/download" \
    -H "Authorization: Bearer $JWT_TOKEN")

if [ "$DOWNLOAD_CODE" != "200" ] && [ "$DOWNLOAD_CODE" != "206" ]; then
    log_error "Download failed with HTTP $DOWNLOAD_CODE"
    rm -f "$OUTPUT_FILE"
    exit 1
fi

if [ ! -s "$OUTPUT_FILE" ]; then
    log_error "Downloaded file is empty."
    rm -f "$OUTPUT_FILE"
    exit 1
fi

UPSCALED_SIZE=$(stat -f%z "$OUTPUT_FILE" 2>/dev/null || stat -c%s "$OUTPUT_FILE" 2>/dev/null || echo "Unknown")
UPSCALED_DIMS=$(get_image_dimensions "$OUTPUT_FILE")

log_success "Result saved to: $OUTPUT_FILE"

log_phase "VALIDATION & VISUAL INSPECTION"

echo "Input  Image : $TEST_IMAGE"
echo "  - Dimensions: $ORIG_DIMS"
echo "  - File Size : $ORIG_SIZE bytes"
echo ""
echo "Output Image : $OUTPUT_FILE"
echo "  - Dimensions: $UPSCALED_DIMS"
echo "  - File Size : $UPSCALED_SIZE bytes"
echo ""

log_info "Attempting to launch image viewer..."
if open_image_viewer "$OUTPUT_FILE"; then
    log_success "Image launched in viewer."
else
    log_warning "No graphic desktop or CLI image viewer detected."
    log_info "Inspect the file manually with:"
    echo "  open \"$OUTPUT_FILE\"        (macOS)"
    echo "  xdg-open \"$OUTPUT_FILE\"    (Linux desktop)"
fi
