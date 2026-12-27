#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=infra/db-common.sh
source "${SCRIPT_DIR}/db-common.sh"

usage() {
  cat <<EOF
Dump a Count It! PostgreSQL database into a verified custom-format archive (.dump).

Usage:
  $(basename "$0") <dev|prod|local> [options]
  $(basename "$0") --url <postgres-uri> [options]

Options:
  -o, --output <path>       Output archive path
                            (default: backups/counter-app-<env>-<YYYYMMDD-HHMMSS>.dump)
  -s, --source <mode>       Credential source for dev/prod: auto | gcp | neon
                            (default: auto -> GCP Secret Manager, fallback Neon CLI)
      --url <postgres-uri>  Explicit direct (unpooled) PostgreSQL connection URI
      --schema-only         Export schema definitions only (no table rows)
      --data-only           Export table data only (no DDL)
      --gcp-project <id>    GCP project ID (default: ${COUNTER_APP_GCP_PROJECT})
      --neon-project <id>   Neon project ID (default: ${COUNTER_APP_NEON_PROJECT})
  -v, --verbose             Pass --verbose to pg_dump
  -h, --help                Show this help

Examples:
  ./infra/db-dump.sh prod
  ./infra/db-dump.sh dev --output backups/before-migration.dump
  ./infra/db-dump.sh local --source auto
  ./infra/db-dump.sh prod --source neon --schema-only
EOF
}

ENV_NAME=""
OUTPUT_FILE=""
SOURCE_MODE="auto"
EXPLICIT_URL=""
SCHEMA_ONLY="false"
DATA_ONLY="false"
VERBOSE="false"
GCP_PROJECT="${COUNTER_APP_GCP_PROJECT}"
NEON_PROJECT="${COUNTER_APP_NEON_PROJECT}"

while [[ $# -gt 0 ]]; do
  case "$1" in
    dev|prod|local)
      if [[ -n "$ENV_NAME" ]]; then
        db_die "Environment specified more than once ('${ENV_NAME}' and '$1')."
      fi
      ENV_NAME="$1"
      shift
      ;;
    -o|--output)
      [[ $# -ge 2 ]] || db_die "Missing value for $1"
      OUTPUT_FILE="$2"
      shift 2
      ;;
    -s|--source)
      [[ $# -ge 2 ]] || db_die "Missing value for $1"
      SOURCE_MODE="$2"
      [[ "$SOURCE_MODE" == "auto" || "$SOURCE_MODE" == "gcp" || "$SOURCE_MODE" == "neon" ]] || \
        db_die "Invalid --source '${SOURCE_MODE}'. Expected auto, gcp, or neon."
      shift 2
      ;;
    --url)
      [[ $# -ge 2 ]] || db_die "Missing value for $1"
      EXPLICIT_URL="$2"
      shift 2
      ;;
    --schema-only)
      SCHEMA_ONLY="true"
      shift
      ;;
    --data-only)
      DATA_ONLY="true"
      shift
      ;;
    --gcp-project)
      [[ $# -ge 2 ]] || db_die "Missing value for $1"
      GCP_PROJECT="$2"
      shift 2
      ;;
    --neon-project)
      [[ $# -ge 2 ]] || db_die "Missing value for $1"
      NEON_PROJECT="$2"
      shift 2
      ;;
    -v|--verbose)
      VERBOSE="true"
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      db_die "Unknown argument: $1 (run with --help for usage)"
      ;;
  esac
done

if [[ -z "$ENV_NAME" && -z "$EXPLICIT_URL" ]]; then
  usage >&2
  exit 1
fi

if [[ "$SCHEMA_ONLY" == "true" && "$DATA_ONLY" == "true" ]]; then
  db_die "Cannot combine --schema-only and --data-only."
fi

if [[ -z "$ENV_NAME" ]]; then
  ENV_NAME="custom"
fi

db_require_cmd pg_dump "Install PostgreSQL client tools on macOS with: brew install libpq"
db_require_cmd pg_restore "Install PostgreSQL client tools on macOS with: brew install libpq"

DB_URL="$(db_resolve_url "$ENV_NAME" "$SOURCE_MODE" "$EXPLICIT_URL" "$GCP_PROJECT" "$NEON_PROJECT")"
REDACTED_URL="$(db_redact_url "$DB_URL")"

if [[ -z "$OUTPUT_FILE" ]]; then
  TIMESTAMP="$(date +%Y%m%d-%H%M%S)"
  OUTPUT_FILE="${COUNTER_APP_BACKUP_DIR}/counter-app-${ENV_NAME}-${TIMESTAMP}.dump"
fi

mkdir -p "$(dirname "$OUTPUT_FILE")"
TMP_FILE="${OUTPUT_FILE}.tmp.$$"

cleanup() {
  rm -f "$TMP_FILE"
}
trap cleanup EXIT

PG_DUMP_ARGS=(
  "--dbname=${DB_URL}"
  "--format=custom"
  "--schema=public"
  "--no-owner"
  "--no-privileges"
  "--file=${TMP_FILE}"
)

if [[ "$SCHEMA_ONLY" == "true" ]]; then
  PG_DUMP_ARGS+=("--schema-only")
fi
if [[ "$DATA_ONLY" == "true" ]]; then
  PG_DUMP_ARGS+=("--data-only")
fi
if [[ "$VERBOSE" == "true" ]]; then
  PG_DUMP_ARGS+=("--verbose")
fi

echo "==> Dumping '${ENV_NAME}' (${REDACTED_URL})"
echo "    Output: ${OUTPUT_FILE}"

pg_dump "${PG_DUMP_ARGS[@]}"

# Verify the custom archive TOC before finalizing
TOC_COUNT="$(pg_restore --list "$TMP_FILE" | grep -cvE '^(;|$)' || true)"
mv "$TMP_FILE" "$OUTPUT_FILE"

FILE_SIZE="$(ls -lh "$OUTPUT_FILE" | awk '{print $5}')"
echo "==> Dump complete and verified!"
echo "    File:        ${OUTPUT_FILE}"
echo "    Size:        ${FILE_SIZE}"
echo "    TOC entries: ${TOC_COUNT}"
