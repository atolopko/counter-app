#!/usr/bin/env bash
set -euo pipefail

# Deploy Count It! API to Google Cloud Run (Free Tier friendly: scales to zero)
# Usage:
#   ./infra/deploy-cloud-run.sh dev  <GCP_PROJECT_ID> <FIREBASE_PROJECT_ID> <INITIAL_ADMIN_EMAIL> [REGION]
#   ./infra/deploy-cloud-run.sh prod <GCP_PROJECT_ID> <FIREBASE_PROJECT_ID> <INITIAL_ADMIN_EMAIL> [REGION]

ENV_NAME="${1:-}"
GCP_PROJECT_ID="${2:-}"
FIREBASE_PROJECT_ID="${3:-}"
INITIAL_ADMIN_EMAIL="${4:-}"
REGION="${5:-us-east1}"

export PATH="/opt/homebrew/share/google-cloud-sdk/bin:$PATH"
export CLOUDSDK_METRICS_ENVIRONMENT="${CLOUDSDK_METRICS_ENVIRONMENT:+$CLOUDSDK_METRICS_ENVIRONMENT }datacloud.antigravity"

if [[ "$ENV_NAME" != "dev" && "$ENV_NAME" != "prod" ]]; then
  echo "Usage: $0 <dev|prod> <GCP_PROJECT_ID> <FIREBASE_PROJECT_ID> <INITIAL_ADMIN_EMAIL> [REGION]"
  exit 1
fi

if [[ -z "$GCP_PROJECT_ID" || -z "$FIREBASE_PROJECT_ID" || -z "$INITIAL_ADMIN_EMAIL" ]]; then
  echo "Error: GCP_PROJECT_ID, FIREBASE_PROJECT_ID, and INITIAL_ADMIN_EMAIL are required."
  exit 1
fi

SERVICE_NAME="counter-app-api-${ENV_NAME}"
SECRET_DB_NAME="counter-app-db-url-${ENV_NAME}"
SECRET_DB_UNPOOLED_NAME="counter-app-db-url-unpooled-${ENV_NAME}"
REPO_NAME="counter-app"
IMAGE_URI="${REGION}-docker.pkg.dev/${GCP_PROJECT_ID}/${REPO_NAME}/${SERVICE_NAME}:latest"

echo "==> Deploying ${SERVICE_NAME} to project ${GCP_PROJECT_ID} (${REGION})..."

# Ensure required APIs are enabled
gcloud services enable \
  run.googleapis.com \
  cloudbuild.googleapis.com \
  artifactregistry.googleapis.com \
  secretmanager.googleapis.com \
  logging.googleapis.com \
  monitoring.googleapis.com \
  --project="${GCP_PROJECT_ID}"

# Create Artifact Registry repository if needed
if ! gcloud artifacts repositories describe "${REPO_NAME}" --location="${REGION}" --project="${GCP_PROJECT_ID}" >/dev/null 2>&1; then
  gcloud artifacts repositories create "${REPO_NAME}" \
    --repository-format=docker \
    --location="${REGION}" \
    --project="${GCP_PROJECT_ID}"
fi

# Build container remotely with Cloud Build (no local Docker required!)
gcloud builds submit \
  --project="${GCP_PROJECT_ID}" \
  --config=infra/cloudbuild.yaml \
  --substitutions="_IMAGE_URI=${IMAGE_URI}" \
  --quiet \
  .

# Deploy to Cloud Run (scales to 0; migrations execute idempotently on startup)
gcloud run deploy "${SERVICE_NAME}" \
  --project="${GCP_PROJECT_ID}" \
  --region="${REGION}" \
  --image="${IMAGE_URI}" \
  --platform=managed \
  --allow-unauthenticated \
  --min-instances=0 \
  --max-instances=2 \
  --cpu=1 \
  --memory=512Mi \
  --set-env-vars="APP_ENV=${ENV_NAME},NODE_ENV=production,AUTH_MODE=firebase,FIREBASE_PROJECT_ID=${FIREBASE_PROJECT_ID},INITIAL_ADMIN_EMAIL=${INITIAL_ADMIN_EMAIL},LOG_LEVEL=info" \
  --set-secrets="DATABASE_URL=${SECRET_DB_NAME}:latest,DATABASE_URL_UNPOOLED=${SECRET_DB_UNPOOLED_NAME}:latest" \
  --quiet

SERVICE_URL="$(gcloud run services describe "${SERVICE_NAME}" --project="${GCP_PROJECT_ID}" --region="${REGION}" --format='value(status.url)')"
echo ""
echo "==> Deployed ${SERVICE_NAME} successfully!"
echo "    URL:     ${SERVICE_URL}"
echo "    Health:  ${SERVICE_URL}/health"
echo "    Ready:   ${SERVICE_URL}/ready"
echo "    Swagger: ${SERVICE_URL}/docs"
echo ""
echo "Verify with E2E smoke test:"
echo "  E2E_BASE_URL=${SERVICE_URL} E2E_AUTH_TOKEN='<firebase_id_token>' npm run test:e2e"
