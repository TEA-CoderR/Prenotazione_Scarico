#!/usr/bin/env bash
# Test platform (staging) next to the real one, on the same server, with its own database:
# new store-app features are tried here before they reach the stores. Costs nothing extra
# (one more app + one more PostgreSQL; the script stops if the server is short of memory or disk).
#
#   sudo ./deploy/staging.sh            # first time: set up; later: update to the latest main
#   sudo ./deploy/staging.sh my-branch  # try a branch (e.g. a pull request) before it is merged
#
# It lives in /opt/prenotazione-scarico-staging, Docker project "scarico-staging", app on 127.0.0.1:3011.
# No e-mails are sent (SMTP_USER empty: mails go to the log) and it has no key for the purchasing
# program unless you add one, so nothing here touches the real stores, carriers or orders.
# Publish it like the real one with deploy/nginx-prenota.conf: server_name staging.<domain>, port 3011.
set -euo pipefail
BRANCH="${1:-main}"
DIR=/opt/prenotazione-scarico-staging
REPO=https://github.com/TEA-CoderR/Prenotazione_Scarico.git

free_mb=$(awk '/MemAvailable/ {print int($2/1024)}' /proc/meminfo)
free_disk_gb=$(df -Pk /opt | awk 'NR==2 {print int($4/1048576)}')
echo "Memory available: ${free_mb} MB · disk free: ${free_disk_gb} GB"
if [ "$free_mb" -lt 700 ] || [ "$free_disk_gb" -lt 3 ]; then
  echo "Not enough room for a test platform (needs ~700 MB memory and 3 GB disk free). Nothing changed."; exit 1
fi

if [ ! -d "$DIR/.git" ]; then git clone "$REPO" "$DIR"; fi
cd "$DIR"
git fetch origin "$BRANCH"
git checkout -B staging "FETCH_HEAD"

if [ ! -f .env ]; then
  read -rp "Test platform address (e.g. https://staging.prenota.casa-te.com): " URL
  cat > .env <<ENV
APP_URL=${URL}
DOMAIN=$(echo "$URL" | sed -E 's#^https?://##; s#/.*##')
COMPOSE_PROFILES=
APP_PORT=3011
POSTGRES_PASSWORD=$(openssl rand -hex 24)
SMTP_USER=
ERP_API_TOKEN=
ENV
  echo "Created $DIR/.env"
fi

docker compose -p scarico-staging up -d --build db app
for i in $(seq 1 60); do
  if docker compose -p scarico-staging exec -T app wget -qO- http://127.0.0.1:3000/api/health 2>/dev/null | grep -q '"ok":true'; then
    echo "Test platform running ($BRANCH) on 127.0.0.1:3011."
    echo "First admin: docker compose -p scarico-staging exec app node dist-scripts/create-user.js --email you@casa-te.com --name 'Nome' --role admin"
    exit 0
  fi
  sleep 3
done
echo "Not healthy yet. Logs: docker compose -p scarico-staging logs app"; exit 1
