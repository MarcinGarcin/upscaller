#!/bin/sh
set -e
cat > /usr/share/nginx/html/config.js <<JS
window.APP_CONFIG = { apiUrl: "${API_URL:-}" };
JS
