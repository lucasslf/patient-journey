#!/usr/bin/env bash
# Deploy arm64 API/web images to the pilot host. Invoked via SSM by the
# deploy workflow (no SSH on this host):
#   /opt/pj/deploy.sh <git-sha>
# Pulls <ecr>:<sha>-arm64, restarts api+web, waits for /api/health via
# the local proxy, and rolls back to the previous tags on failure.
set -euo pipefail
cd /opt/pj
sha="${1:?usage: deploy.sh <git-sha>}"
# shellcheck disable=SC1091
set -a; . ./.env; set +a

registry="${API_ECR_URL%%/*}"
aws ecr get-login-password --region "$AWS_REGION" \
  | docker login --username AWS --password-stdin "$registry" > /dev/null

# Refresh secrets/PWA on every deploy so rotations propagate.
./refresh-env.sh
aws s3 sync "s3://$PWA_BUCKET/" /opt/pj/pwa/ --delete --only-show-errors

prev_api="$API_IMAGE"; prev_web="$WEB_IMAGE"
sed -i "s|^API_IMAGE=.*|API_IMAGE=$API_ECR_URL:$sha-arm64|" .env
sed -i "s|^WEB_IMAGE=.*|WEB_IMAGE=$WEB_ECR_URL:$sha-arm64|" .env
# shellcheck disable=SC1091
set -a; . ./.env; set +a

docker compose --profile app pull api web
docker compose --profile app up -d db api web proxy

for _ in $(seq 1 48); do
  if curl -fsS --max-time 10 http://127.0.0.1/api/health | grep -q '"status"'; then
    echo "deploy ok sha=$sha"
    docker image prune -f > /dev/null
    exit 0
  fi
  sleep 10
done

echo "health check failed; rolling back to $prev_api / $prev_web" >&2
sed -i "s|^API_IMAGE=.*|API_IMAGE=$prev_api|" .env
sed -i "s|^WEB_IMAGE=.*|WEB_IMAGE=$prev_web|" .env
docker compose --profile app up -d api web proxy
exit 1
