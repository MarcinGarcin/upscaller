#!/bin/bash
# Regenerates all ONNX models + models/manifest.json (downloads pretrained weights, checks sha256).
# Extra arguments are passed to generate.py (e.g. --only compact --fp16).
set -euo pipefail
cd "$(dirname "$0")/.."

VENV_DIR="scripts/model_export/.venv"
if [ ! -d "$VENV_DIR" ]; then
    python3 -m venv "$VENV_DIR"
fi
source "$VENV_DIR/bin/activate"

pip install --quiet --upgrade pip
pip install --quiet -r scripts/model_export/requirements.txt

python scripts/model_export/generate.py "$@"
python scripts/model_export/verify_onnx.py models/manifest.json

deactivate
chmod -R a+rX models/
