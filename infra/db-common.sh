#!/usr/bin/env bash
# Shared helpers for Count It! PostgreSQL dump & restore scripts.
# Sourced by infra/db-dump.sh and infra/db-restore.sh.

# Ensure Homebrew keg-only libpq (pg_dump/pg_restore/psql) and gcloud/neon CLIs are reachable
export PATH="/opt/homebrew/opt/libpq/bin:/usr/local/opt/libpq/bin:/opt/homebrew/share/google-cloud-sdk/bin:$HOME/.local/bin:$PATH"
export CLOUDSDK_METRICS_ENVIRONMENT="${CLOUDSDK_METRICS_ENVIRONMENT:+$CLOUDSDK_METRICS_ENVIRONMENT }datacloud.antigravity"

DB_COMMON_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
COUNTER_APP_REPO_ROOT="$(cd "${DB_COMMON_DIR}/.." && pwd)"
COUNTER_APP_GCP_PROJECT="${COUNTER_APP_GCP_PROJECT:-counter-app-202612}"
COUNTER_APP_NEON_PROJECT="${COUNTER_APP_NEON_PROJECT:-<set-neon-project-id>}"
COUNTER_APP_BACKUP_DIR="${COUNTER_APP_BACKUP_DIR:-${COUNTER_APP_REPO_ROOT}/backups}"

db_log() {
  printf '%s\n' "$*" >&2
}

db_err() {
  printf 'Error: %s\n' "$*" >&2
}

db_die() {
  db_err "$*"
  exit 1
}

db_require_cmd() {
  local cmd="$1"
  local hint="${2:-}"
  if ! command -v "$cmd" >/dev/null 2>&1; then
    if [[ -n "$hint" ]]; then
      db_die "Required command '${cmd}' not found on PATH. ${hint}"
    else
      db_die "Required command '${cmd}' not found on PATH."
    fi
  fi
}

db_redact_url() {
  local url="$1"
  printf '%s' "$url" | sed -E 's#(postgres(ql)?://[^:/@]+:)[^@]+@#\1***@#'
}

db_is_pooled_url() {
  local url="$1"
  [[ "$url" =~ @[^/]*-pooler\. ]]
}

db_validate_direct_url() {
  local url="$1"
  local label="${2:-target}"

  if [[ ! "$url" =~ ^postgres(ql)?:// ]]; then
    db_die "Invalid PostgreSQL URL for '${label}' (must start with postgres:// or postgresql://)."
  fi

  if db_is_pooled_url "$url"; then
    db_die "Refusing pooled '-pooler' URL for '${label}' ($(db_redact_url "$url")). pg_dump/pg_restore require a direct/unpooled Neon endpoint (remove '-pooler' or use DATABASE_URL_UNPOOLED)."
  fi
}

# Read a single key from a dotenv file without evaluating shell code
db_read_env_var() {
  local file="$1"
  local target_key="$2"
  [[ -f "$file" ]] || return 1

  local line trimmed key val
  while IFS= read -r line || [[ -n "$line" ]]; do
    trimmed="${line#"${line%%[![:space:]]*}"}"
    trimmed="${trimmed%"${trimmed##*[![:space:]]}"}"
    [[ -z "$trimmed" || "$trimmed" == \#* ]] && continue
    [[ "$trimmed" == export\ * ]] && trimmed="${trimmed#export }"
    [[ "$trimmed" != *=* ]] && continue

    key="${trimmed%%=*}"
    key="${key%"${key##*[![:space:]]}"}"
    [[ "$key" != "$target_key" ]] && continue

    val="${trimmed#*=}"
    val="${val#"${val%%[![:space:]]*}"}"
    if [[ ( "$val" == \"*\" && "$val" == *\" ) || ( "$val" == \'*\' && "$val" == *\' ) ]]; then
      val="${val:1:${#val}-2}"
    fi
    printf '%s' "$val"
    return 0
  done < "$file"
  return 1
}

db_resolve_local_url() {
  local env_files=(
    "${COUNTER_APP_REPO_ROOT}/apps/api/.env.local"
    "${COUNTER_APP_REPO_ROOT}/apps/api/.env"
    "${COUNTER_APP_REPO_ROOT}/.env.local"
    "${COUNTER_APP_REPO_ROOT}/.env"
  )

  if [[ "${FORCE_PGLITE:-}" == "true" ]]; then
    db_die "FORCE_PGLITE=true is set. pg_dump/pg_restore require a PostgreSQL server URI (unset FORCE_PGLITE or pass --url)."
  fi

  local url=""
  if [[ -n "${DATABASE_URL_UNPOOLED:-}" ]]; then
    url="${DATABASE_URL_UNPOOLED}"
    db_log "-> Using DATABASE_URL_UNPOOLED from current environment"
  elif [[ -n "${DATABASE_URL:-}" ]]; then
    url="${DATABASE_URL}"
    db_log "-> Using DATABASE_URL from current environment"
  else
    local f
    for f in "${env_files[@]}"; do
      if url="$(db_read_env_var "$f" "DATABASE_URL_UNPOOLED" || true)" && [[ -n "$url" ]]; then
        db_log "-> Using DATABASE_URL_UNPOOLED from ${f#"${COUNTER_APP_REPO_ROOT}/"}"
        break
      fi
      if url="$(db_read_env_var "$f" "DATABASE_URL" || true)" && [[ -n "$url" ]]; then
        db_log "-> Using DATABASE_URL from ${f#"${COUNTER_APP_REPO_ROOT}/"}"
        break
      fi
    done
  fi

  if [[ -z "$url" ]]; then
    db_die "No DATABASE_URL_UNPOOLED or DATABASE_URL found in environment or .env.local/.env. Run 'neon checkout dev && neon env pull' or pass --url."
  fi

  printf '%s' "$url"
}

db_resolve_cloud_url() {
  local env_name="$1"
  local source_mode="$2"
  local gcp_project="$3"
  local neon_project="$4"

  local secret_name neon_branch
  case "$env_name" in
    dev)
      secret_name="counter-app-db-url-unpooled-dev"
      neon_branch="dev"
      ;;
    prod)
      secret_name="counter-app-db-url-unpooled-prod"
      neon_branch="production"
      ;;
    *)
      db_die "Unsupported cloud environment '${env_name}' (expected dev or prod)."
      ;;
  esac

  local url=""

  if [[ "$source_mode" == "auto" || "$source_mode" == "gcp" ]]; then
    if command -v gcloud >/dev/null 2>&1; then
      if url="$(gcloud secrets versions access latest --secret="${secret_name}" --project="${gcp_project}" 2>/dev/null | tr -d '\r\n')" && [[ -n "$url" ]]; then
        db_log "-> Resolved '${env_name}' direct URL from GCP Secret Manager (${secret_name})"
        printf '%s' "$url"
        return 0
      elif [[ "$source_mode" == "gcp" ]]; then
        db_die "Failed to read secret '${secret_name}' from GCP project '${gcp_project}'. Check 'gcloud auth list' and Secret Manager permissions."
      else
        db_log "-> GCP Secret Manager lookup for '${secret_name}' unavailable; falling back to Neon CLI..."
      fi
    elif [[ "$source_mode" == "gcp" ]]; then
      db_die "gcloud CLI not found on PATH; cannot fetch '${secret_name}'."
    fi
  fi

  if [[ "$source_mode" == "auto" || "$source_mode" == "neon" ]]; then
    if command -v neon >/dev/null 2>&1; then
      if url="$(neon connection-string "${neon_branch}" --project-id "${neon_project}" --ssl require 2>/dev/null | tr -d '\r\n')" && [[ -n "$url" ]]; then
        db_log "-> Resolved '${env_name}' direct URL from Neon CLI (branch '${neon_branch}')"
        printf '%s' "$url"
        return 0
      elif [[ "$source_mode" == "neon" ]]; then
        db_die "Failed to fetch Neon connection string for branch '${neon_branch}' (project '${neon_project}'). Run 'neon login' first."
      fi
    elif [[ "$source_mode" == "neon" ]]; then
      db_die "neon CLI not found on PATH; install with 'npm i -g neon@latest' and run 'neon login'."
    fi
  fi

  db_die "Could not resolve '${env_name}' database URL from GCP Secret Manager (${secret_name}) or Neon CLI (branch '${neon_branch}'). Sign in with 'gcloud auth login' or 'neon login', or pass --url."
}

# Resolve a direct PostgreSQL URL for <env|local|custom>
db_resolve_url() {
  local env_name="$1"
  local source_mode="${2:-auto}"
  local explicit_url="${3:-}"
  local gcp_project="${4:-$COUNTER_APP_GCP_PROJECT}"
  local neon_project="${5:-$COUNTER_APP_NEON_PROJECT}"

  local url=""
  if [[ -n "$explicit_url" ]]; then
    url="$explicit_url"
    db_log "-> Using explicit --url connection string"
  else
    case "$env_name" in
      local)
        url="$(db_resolve_local_url)"
        ;;
      dev|prod)
        url="$(db_resolve_cloud_url "$env_name" "$source_mode" "$gcp_project" "$neon_project")"
        ;;
      *)
        db_die "Unknown environment '${env_name}'. Expected one of: dev, prod, local (or pass --url)."
        ;;
    esac
  fi

  db_validate_direct_url "$url" "$env_name"
  printf '%s' "$url"
}

# Print a compact summary of core Count It! table counts on a PostgreSQL database
db_print_summary() {
  local url="$1"
  local label="${2:-Database}"

  local table_count
  table_count="$(psql "$url" -At -v ON_ERROR_STOP=1 -c "
    SELECT COUNT(*)
    FROM information_schema.tables
    WHERE table_schema = 'public' AND table_type = 'BASE TABLE';
  ")"

  if [[ "$table_count" -eq 0 ]]; then
    printf '   %s state: empty (0 tables in public schema)\n' "$label"
    return 0
  fi

  # Query each expected table cleanly only if it exists
  local summary_parts=()
  local tbl cnt exists
  for tbl in users counters event_logs client_migrations; do
    exists="$(psql "$url" -At -v ON_ERROR_STOP=1 -c "SELECT CASE WHEN to_regclass('public.${tbl}') IS NOT NULL THEN 1 ELSE 0 END;")"
    if [[ "$exists" == "1" ]]; then
      cnt="$(psql "$url" -At -v ON_ERROR_STOP=1 -c "SELECT COUNT(*) FROM public.${tbl};")"
      summary_parts+=("${tbl}=${cnt}")
    fi
  done

  local latest_mig="none"
  exists="$(psql "$url" -At -v ON_ERROR_STOP=1 -c "SELECT CASE WHEN to_regclass('public.schema_migrations') IS NOT NULL THEN 1 ELSE 0 END;")"
  if [[ "$exists" == "1" ]]; then
    latest_mig="$(psql "$url" -At -v ON_ERROR_STOP=1 -c "SELECT COALESCE(MAX(filename), 'none') FROM public.schema_migrations;")"
  fi

  printf '   %s state: %s table(s) in public | latest_migration=%s\n' "$label" "$table_count" "$latest_mig"
  if [[ "${#summary_parts[@]}" -gt 0 ]]; then
    printf '   Row counts: %s\n' "${summary_parts[*]}"
  fi
}
