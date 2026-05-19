# Production Deployment Guide

## Overview

This guide covers deploying the Face Match API in production environments: bare-metal/VM, reverse proxy with Nginx, and systemd service management.

---

## 1. System Requirements

| Resource | Minimum        | Recommended          |
|----------|---------------|----------------------|
| CPU      | 2 cores        | 4+ cores             |
| RAM      | 2 GB           | 4 GB                 |
| Disk     | 500 MB         | 1 GB                 |
| Python   | 3.9            | 3.11                 |
| OS       | Linux (Ubuntu 22.04+) | Ubuntu 22.04  |

---

## 2. Install Application

```bash
# Create a dedicated user
sudo useradd -m -s /bin/bash faceapi
sudo su - faceapi

# Clone and set up
git clone <repo-url> /home/faceapi/face-match-api
cd /home/faceapi/face-match-api

python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
```

---

## 3. Configure Environment

Create `/home/faceapi/face-match-api/.env`:

```ini
APP_NAME=Face Match API
VERSION=1.0.0
LOG_LEVEL=INFO
LOG_FORMAT=json
HOST=127.0.0.1         # bind to localhost when behind a reverse proxy
PORT=8000
MODEL_DIR=/home/faceapi/face-match-api/models
INSIGHTFACE_MODEL_NAME=buffalo_sc
ALLOW_MODEL_DOWNLOAD=false
DEVICE=cpu
THRESHOLD=0.45
ALLOW_MULTIPLE_FACES=false
CORS_ORIGINS=["https://yourdomain.com"]
ENABLE_DOCS=false      # disable interactive docs in production
```

> Set `HOST=127.0.0.1` when running behind Nginx to prevent direct external access.

---

## 4. Run with Multiple Workers (Gunicorn + Uvicorn)

Install Gunicorn:
```bash
pip install gunicorn
```

Start with 4 workers:
```bash
gunicorn app.main:app \
  -w 4 \
  -k uvicorn.workers.UvicornWorker \
  --bind 127.0.0.1:8000 \
  --timeout 120 \
  --access-logfile - \
  --error-logfile -
```

> Each worker loads the full InsightFace model (~150 MB RAM per worker). Scale `w` based on available RAM.

---

## 5. systemd Service

Create `/etc/systemd/system/face-match-api.service`:

```ini
[Unit]
Description=Face Match API
After=network.target

[Service]
Type=exec
User=faceapi
Group=faceapi
WorkingDirectory=/home/faceapi/face-match-api
EnvironmentFile=/home/faceapi/face-match-api/.env
ExecStart=/home/faceapi/face-match-api/.venv/bin/gunicorn app.main:app \
    -w 2 \
    -k uvicorn.workers.UvicornWorker \
    --bind 127.0.0.1:8000 \
    --timeout 120
Restart=on-failure
RestartSec=5
StandardOutput=journal
StandardError=journal
SyslogIdentifier=face-match-api

[Install]
WantedBy=multi-user.target
```

Enable and start:
```bash
sudo systemctl daemon-reload
sudo systemctl enable face-match-api
sudo systemctl start face-match-api
sudo systemctl status face-match-api
```

View logs:
```bash
sudo journalctl -u face-match-api -f
```

---

## 6. Nginx Reverse Proxy

Install Nginx:
```bash
sudo apt install nginx
```

Create `/etc/nginx/sites-available/face-match-api`:

```nginx
server {
    listen 80;
    server_name yourdomain.com;

    # Redirect HTTP to HTTPS
    return 301 https://$host$request_uri;
}

server {
    listen 443 ssl http2;
    server_name yourdomain.com;

    ssl_certificate     /etc/letsencrypt/live/yourdomain.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/yourdomain.com/privkey.pem;

    # Upload size limit for face images
    client_max_body_size 20M;

    location / {
        proxy_pass         http://127.0.0.1:8000;
        proxy_http_version 1.1;
        proxy_set_header   Host              $host;
        proxy_set_header   X-Real-IP         $remote_addr;
        proxy_set_header   X-Forwarded-For   $proxy_add_x_forwarded_for;
        proxy_set_header   X-Forwarded-Proto $scheme;
        proxy_read_timeout 120s;
    }
}
```

Enable the site:
```bash
sudo ln -s /etc/nginx/sites-available/face-match-api /etc/nginx/sites-enabled/
sudo nginx -t
sudo systemctl reload nginx
```

---

## 7. TLS / HTTPS (Let's Encrypt)

```bash
sudo apt install certbot python3-certbot-nginx
sudo certbot --nginx -d yourdomain.com
```

Auto-renewal is configured by the certbot package automatically.

---

## 8. Health Monitoring

The `/api/v1/health` endpoint can be polled by monitoring tools:

```bash
# Simple cron-based check
curl -sf http://localhost:8000/api/v1/health || systemctl restart face-match-api
```

Or use an uptime monitor (UptimeRobot, Prometheus, etc.) pointing at:
```
https://yourdomain.com/api/v1/health
```

---

## 9. Security Checklist

- [ ] `ENABLE_DOCS=false` in production (disables `/docs` and `/redoc`)
- [ ] `HOST=127.0.0.1` (not publicly exposed — reverse proxy only)
- [ ] `CORS_ORIGINS` restricted to your domain(s)
- [ ] TLS certificate installed and HTTP → HTTPS redirect active
- [ ] Application running as non-root user (`faceapi`)
- [ ] `ALLOW_MODEL_DOWNLOAD=false` (no outbound model downloads in production)
- [ ] File upload size limited in Nginx (`client_max_body_size 20M`)
