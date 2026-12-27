#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=infra/db-common.sh
source "${SCRIPT_DIR}/db-common.sh"

usage() {
  cat <<EOF
Drop & replace a Count It! PostgreSQL database from a custom-format archive (.dump).

WARNING: This drops and recreates the entire 'public' schema on the target database.
By default, it offers to back up the destination database first and requires explicit
typed confirmation before modifying any data.

Usage:
  $(basename "$0") <dev|prod|local> <dump-file> [options]
  $(basename "$0") --url <postgres-uri> <dump-file> [options]

Options:
  -s, --source <mode>          Credential source for dev/prod: auto | gcp | neon
                               (default: auto -> GCP Secret Manager, fallback Neon CLI)
      --url <postgres-uri>     Explicit direct (unpooled) PostgreSQL connection URI
      --backup-first           Automatically dump destination DB before wiping
      --no-backup-first        Skip pre-restore destination backup offer
      --backup-output <path>   Custom path for the pre-restore safety backup
  -y, --yes                    Skip interactive confirmation prompt
                               (still creates safety backup unless --no-backup-first)
      --confirm-prod           Required alongside --yes when restoring into 'prod'
      --gcp-project <id>       GCP project ID (default: ${COUNTER_APP_GCP_PROJECT})
      --neon-project <id>      Neon project ID (default: ${COUNTER_APP_NEON_PROJECT})
  -v, --verbose                Pass --verbose to pg_restore
  -h, --help                   Show this help

Examples:
  # Clone prod dump into dev (interactive: offers dev backup + asks confirmation)
  ./infra/db-dump.sh prod
  ./infra/db-restore.sh dev backups/counter-app-prod-20261227-170000.dump

  # Non-interactive restore into dev with automatic pre-restore safety backup
  ./infra/db-restore.sh dev backups/counter-app-prod.dump --backup-first --yes
EOF
}

ENV_NAME=""
DUMP_FILE=""
SOURCE_MODE="auto"
EXPLICIT_URL=""
BACKUP_MODE="ask"   # ask | yes | no
BACKUP_OUTPUT=""
AUTO_YES="false"
CONFIRM_PROD="false"
VERBOSE="false"
GCP_PROJECT="${COUNTER_APP_GCP_PROJECT}"
NEON_PROJECT="${COUNTER_APP_NEON_PROJECT}"

while [[ $# -gt 0 ]]; do
  case "$1" in
    dev|prod|local)
      if [[ -z "$ENV_NAME" ]]; then
        ENV_NAME="$1"
      elif [[ -z "$DUMP_FILE" ]]; then
        DUMP_FILE="$1"
      else
        db_die "Unexpected positional argument: $1"
      fi
      shift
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
    --backup-first)
      BACKUP_MODE="yes"
      shift
      ;;
    --no-backup-first)
      BACKUP_MODE="no"
      shift
      ;;
    --backup-output)
      [[ $# -ge 2 ]] || db_die "Missing value for $1"
      BACKUP_OUTPUT="$2"
      BACKUP_MODE="yes"
      shift 2
      ;;
    -y|--yes)
      AUTO_YES="true"
      shift
      ;;
    --confirm-prod)
      CONFIRM_PROD="true"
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
    -*)
      db_die "Unknown option: $1 (run with --help for usage)"
      ;;
    *)
      if [[ -z "$DUMP_FILE" ]]; then
        DUMP_FILE="$1"
      else
        db_die "Unexpected positional argument: $1"
      fi
      shift
      ;;
  esac
done

if [[ -z "$DUMP_FILE" ]] || [[ -z "$ENV_NAME" && -z "$EXPLICIT_URL" ]]; then
  usage >&2
  exit 1
fi

if [[ -z "$ENV_NAME" ]]; then
  ENV_NAME="custom"
fi

if [[ ! -f "$DUMP_FILE" || ! -r "$DUMP_FILE" ]]; then
  db_die "Dump file not found or not readable: ${DUMP_FILE}"
fi

db_require_cmd pg_restore "Install PostgreSQL client tools on macOS with: brew install libpq"
db_require_cmd psql "Install PostgreSQL client tools on macOS with: brew install libpq"

# 1. Validate archive integrity before touching any database
echo "==> Validating dump archive: ${DUMP_FILE}"
TOC_COUNT="$(pg_restore --list "$DUMP_FILE" | grep -cvE '^(;|$)' || true)"
if [[ "$TOC_COUNT" -eq 0 ]]; then
  db_die "Archive '${DUMP_FILE}' contains 0 restorable TOC entries."
fi
DUMP_SIZE="$(ls -lh "$DUMP_FILE" | awk '{print $5}')"
echo "    Archive OK (${DUMP_SIZE}, ${TOC_COUNT} TOC entries)"

# 2. Resolve destination direct connection string
DB_URL="$(db_resolve_url "$ENV_NAME" "$SOURCE_MODE" "$EXPLICIT_URL" "$GCP_PROJECT" "$NEON_PROJECT")"
REDACTED_URL="$(db_redact_url "$DB_URL")"

# 3. Inspect target database
echo ""
echo "==> Target database: ${ENV_NAME} (${REDACTED_URL})"
if ! psql "$DB_URL" -At -v ON_ERROR_STOP=1 -c "SELECT 1;" >/dev/null; then
  db_die "Cannot connect to target database '${ENV_NAME}'."
fi
db_print_summary "$DB_URL" "Current '${ENV_NAME}'"

if [[ "$ENV_NAME" == "prod" ]]; then
  echo ""
  echo "!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!"
  echo "  PRODUCTION RESTORE WARNING"
  echo "  You are about to DROP AND REPLACE the entire 'prod' database."
  echo "  All current 'prod' data not present in '${DUMP_FILE}' will be LOST."
  echo "!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!"
fi

# 4. Offer pre-restore safety backup of destination database
TIMESTAMP="$(date +%Y%m%d-%H%M%S)"
DEFAULT_SAFETY_BACKUP="${COUNTER_APP_BACKUP_DIR}/pre-restore-${ENV_NAME}-${TIMESTAMP}.dump"
SAFETY_BACKUP_PATH="${BACKUP_OUTPUT:-$DEFAULT_SAFETY_BACKUP}"

if [[ "$BACKUP_MODE" == "ask" ]]; then
  if [[ "$AUTO_YES" == "true" ]]; then
    # Even with --yes, default to taking a safety backup unless --no-backup-first was passed
    BACKUP_MODE="yes"
  elif [[ -t 0 ]]; then
    echo ""
    printf "Back up current '%s' database to '%s' before wiping? [Y/n]: " "$ENV_NAME" "$SAFETY_BACKUP_PATH"
    read -r REPLY
    case "$REPLY" in
      ""|[yY]|[yY][eE][sS])
        BACKUP_MODE="yes"
        ;;
      [nN]|[nN][oO])
        BACKUP_MODE="no"
        ;;
      *)
        db_die "Unrecognized response '${REPLY}'. Aborting."
        ;;
    esac
  else
    db_die "Non-interactive stdin detected. Pass --backup-first or --no-backup-first along with --yes."
  fi
fi

# 5. Require explicit confirmation before doing anything destructive
if [[ "$AUTO_YES" == "true" ]]; then
  if [[ "$ENV_NAME" == "prod" && "$CONFIRM_PROD" != "true" ]]; then
    db_die "Refusing non-interactive restore to 'prod' without --confirm-prod."
  fi
else
  if [[ ! -t 0 ]]; then
    db_die "Interactive confirmation required. Re-run in a terminal or pass --yes (plus --confirm-prod for prod)."
  fi

  EXPECTED_TOKEN="$ENV_NAME"
  if [[ "$ENV_NAME" == "prod" ]]; then
    EXPECTED_TOKEN="restore-prod"
  elif [[ "$ENV_NAME" == "custom" ]]; then
    EXPECTED_TOKEN="yes"
  fi

  echo ""
  printf "Type '%s' to DROP and REPLACE '%s' with '%s': " "$EXPECTED_TOKEN" "$ENV_NAME" "$(basename "$DUMP_FILE")"
  read -r CONFIRM_INPUT
  if [[ "$CONFIRM_INPUT" != "$EXPECTED_TOKEN" ]]; then
    echo "Confirmation did not match '${EXPECTED_TOKEN}'. Restore cancelled; target database was not modified."
    exit 1
  fi
fi

# 6. Execute pre-restore safety backup if selected
if [[ "$BACKUP_MODE" == "yes" ]]; then
  echo ""
  echo "==> Creating pre-restore safety backup of '${ENV_NAME}'..."
  DUMP_CMD_ARGS=("--output" "$SAFETY_BACKUP_PATH" "--gcp-project" "$GCP_PROJECT" "--neon-project" "$NEON_PROJECT")
  if [[ -n "$EXPLICIT_URL" ]]; then
    DUMP_CMD_ARGS+=("--url" "$DB_URL")
  else
    DUMP_CMD_ARGS+=("$ENV_NAME" "--source" "$SOURCE_MODE")
  fi
  "${SCRIPT_DIR}/db-dump.sh" "${DUMP_CMD_ARGS[@]}"
fi

# 7. Drop & recreate public schema cleanly, then restore atomically
echo ""
echo "==> Dropping and recreating 'public' schema on '${ENV_NAME}'..."
psql "$DB_URL" -v ON_ERROR_STOP=1 -c "
  SET lock_timeout = '10s';
  DROP SCHEMA IF EXISTS public CASCADE;
  CREATE SCHEMA public;
  GRANT ALL ON SCHEMA public TO CURRENT_USER;
  GRANT USAGE ON SCHEMA public TO PUBLIC;
"

echo "==> Restoring '${DUMP_FILE}' into '${ENV_NAME}' (single transaction)..."
PG_RESTORE_ARGS=(
  "--dbname=${DB_URL}"
  "--single-transaction"
  "--exit-on-error"
  "--no-owner"
  "--no-privileges"
  "--schema=public"
)
if [[ "$VERBOSE" == "true" ]]; then
  PG_RESTORE_ARGS+=("--verbose")
fi
PG_RESTORE_ARGS+=("$DUMP_FILE")

pg_restore "${PG_RESTORE_ARGS[@]}"

echo "==> Running ANALYZE on '${ENV_NAME}'..."
psql "$DB_URL" -v ON_ERROR_STOP=1 -c "ANALYZE;"

echo ""
echo "==> Restore complete! Verifying '${ENV_NAME}':"
db_print_summary "$DB_URL" "Restored '${ENV_NAME}'"
echo ""
echo "Note: If restoring an older dump onto a newer schema version, run 'npm run migrate' (or redeploy Cloud Run)."
