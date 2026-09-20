# Upscaler Startup Guide

## Prerequisites

* Docker Engine 24.0+
* Docker Compose v2+
* Java 21 

---

## 1. Running via Docker Compose

**Start the entire stack**
```bash
docker compose up --build -d
```

**Check running containers**
```bash
docker compose ps
```

**Follow runtime logs**
```bash
docker compose logs -f
```

## 2. Storage Initialization

1. Open MinIO Console at http://localhost:9001.
2. Sign in:
   * Username: `minioadmin`
   * Password: `minioadmin`
3. Click **Buckets** -> **Create Bucket**.
4. Set name to `upscaling-tasks` and submit.

