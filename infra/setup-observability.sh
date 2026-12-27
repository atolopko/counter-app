#!/usr/bin/env bash
set -euo pipefail

# Provisions durable GCP Cloud Logging Log-Based Metrics for Count It! API (dev & prod)
# These survive Cloud Run scale-to-zero and stay within GCP Free Tier.
# Usage: ./infra/setup-observability.sh <GCP_PROJECT_ID>

GCP_PROJECT_ID="${1:-}"
if [[ -z "$GCP_PROJECT_ID" ]]; then
  echo "Usage: $0 <GCP_PROJECT_ID>"
  exit 1
fi

export PATH="/opt/homebrew/share/google-cloud-sdk/bin:$PATH"
export CLOUDSDK_METRICS_ENVIRONMENT="${CLOUDSDK_METRICS_ENVIRONMENT:+$CLOUDSDK_METRICS_ENVIRONMENT }datacloud.antigravity"

echo "==> Creating Cloud Logging log-based metrics in project ${GCP_PROJECT_ID}..."

# 1. Request count by env + method + normalized route + statusCode
cat <<'EOF' > /tmp/counter_app_request_count.yaml
name: counter_app_request_count
description: "Count It! API HTTP request count by env, method, route, and statusCode"
filter: 'resource.type="cloud_run_revision" AND jsonPayload.service="counter-app-api" AND jsonPayload.logType="http_request"'
metricDescriptor:
  metricKind: DELTA
  valueType: INT64
  unit: "1"
  labels:
    - key: env
      valueType: STRING
    - key: method
      valueType: STRING
    - key: route
      valueType: STRING
    - key: status_code
      valueType: STRING
labelExtractors:
  env: 'EXTRACT(jsonPayload.env)'
  method: 'EXTRACT(jsonPayload.method)'
  route: 'EXTRACT(jsonPayload.route)'
  status_code: 'EXTRACT(jsonPayload.statusCode)'
EOF

gcloud logging metrics create counter_app_request_count \
  --project="${GCP_PROJECT_ID}" \
  --config-from-file=/tmp/counter_app_request_count.yaml \
  || gcloud logging metrics update counter_app_request_count \
  --project="${GCP_PROJECT_ID}" \
  --config-from-file=/tmp/counter_app_request_count.yaml

# 2. Request latency distribution (ms) by env + method + normalized route
cat <<'EOF' > /tmp/counter_app_request_latency_ms.yaml
name: counter_app_request_latency_ms
description: "Count It! API HTTP request latency (ms) by env, method, and route"
filter: 'resource.type="cloud_run_revision" AND jsonPayload.service="counter-app-api" AND jsonPayload.logType="http_request"'
valueExtractor: 'EXTRACT(jsonPayload.durationMs)'
metricDescriptor:
  metricKind: DELTA
  valueType: DISTRIBUTION
  unit: "ms"
  labels:
    - key: env
      valueType: STRING
    - key: method
      valueType: STRING
    - key: route
      valueType: STRING
labelExtractors:
  env: 'EXTRACT(jsonPayload.env)'
  method: 'EXTRACT(jsonPayload.method)'
  route: 'EXTRACT(jsonPayload.route)'
bucketOptions:
  explicitBuckets:
    bounds: [5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000]
EOF

gcloud logging metrics create counter_app_request_latency_ms \
  --project="${GCP_PROJECT_ID}" \
  --config-from-file=/tmp/counter_app_request_latency_ms.yaml \
  || gcloud logging metrics update counter_app_request_latency_ms \
  --project="${GCP_PROJECT_ID}" \
  --config-from-file=/tmp/counter_app_request_latency_ms.yaml

rm -f /tmp/counter_app_request_count.yaml /tmp/counter_app_request_latency_ms.yaml
echo "==> Log-based metrics ready in Google Cloud Monitoring!"
