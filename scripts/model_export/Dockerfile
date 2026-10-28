FROM python:3.12-slim
WORKDIR /app
COPY scripts/model_export/requirements.txt /app/requirements.txt
RUN pip install --no-cache-dir --extra-index-url https://download.pytorch.org/whl/cpu -r requirements.txt
COPY scripts/model_export/ /app/
COPY samples/checkerboard.png /app/image.png
ENTRYPOINT ["python", "generate.py", "--output-dir", "/models", "--cache-dir", "/tmp/weights", "--sample", "/app/image.png", "--skip-existing"]
