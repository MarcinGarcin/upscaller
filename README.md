# Upscaller

Distributed image upscaling and super-resolution platform.

---

## Prerequisites

* [Docker](https://docs.docker.com/get-docker/) & [Docker Compose](https://docs.docker.com/compose/) (v2+)

---

## Quick Start

### 1. Start the stack

From the project root, run:

```bash
docker compose up -d --build
```

> **Note**: On the first start, the `model-init` container will automatically export and calibrate neural models before the workers and task service launch. This may take 1–2 minutes.

### 2. Access the services

Once running, access the services in your browser:

| Service | URL | Credentials / Notes |
| :--- | :--- | :--- |
| **Web UI** | [http://localhost:3000](http://localhost:3000) | Main interface (register an account to start) |
| **API Gateway** | [http://localhost:8080](http://localhost:8080) | Backend REST API |
| **RabbitMQ Management** | [http://localhost:15672](http://localhost:15672) | `upscaller` / `change-me-rabbit` |
| **MinIO Console** | [http://localhost:9001](http://localhost:9001) | `upscaller-minio` / `change-me-minio` |
| **Dozzle (Log Viewer)** | [http://localhost:8888](http://localhost:8888) | Real-time container logs |

---

## Stopping the App

Stop containers:
```bash
docker compose down
```

Stop containers and wipe all database/storage volumes (fresh start):
```bash
docker compose down -v
```
