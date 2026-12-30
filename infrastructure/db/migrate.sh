#!/usr/bin/env bash
# Runs the SQL files in <service>/src/main/resources/db/migration by hand-triggered command.
# Lists pending files by default; changes the database only with --apply or --mark-applied.
# See README.md, "Migration CSDL", before the first run on a database that already has data.
set -euo pipefail

usage() {
    cat <<'USAGE'
Usage: infrastructure/db/migrate.sh <service> [--env-file FILE] [action]

  <service>                   user | listing | wishlist | rating | booking | payment (with or without "-service")

Actions (default: list pending files, read-only):
  --apply                     run all pending files in order, stop at the first error
  --mark-applied FILE...      record files as applied without running them ("all" = every file)

Connection: <SERVICE>_DB_URL (JDBC), <SERVICE>_DB_USERNAME, <SERVICE>_DB_PASSWORD from the environment,
or from FILE (KEY=value lines, read as text, never executed). Needs psql.
USAGE
}

die() { printf 'error: %s\n' "$*" >&2; exit 1; }

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
service='' action=list env_file=''
marks=()

while [ $# -gt 0 ]; do
    case $1 in
        -h|--help) usage; exit 0 ;;
        --apply)
            [ "$action" = list ] || die 'choose one action'
            action=apply ;;
        --mark-applied)
            [ "$action" = list ] || die 'choose one action'
            action=mark ;;
        --env-file)
            [ $# -ge 2 ] || die '--env-file needs a file'
            env_file=$2; shift ;;
        -*) die "unknown option $1" ;;
        *)
            if [ "$action" = mark ] && [ -n "$service" ]; then
                marks+=("${1##*/}")
            elif [ -z "$service" ]; then
                service=$1
            else
                die "unexpected argument $1"
            fi ;;
    esac
    shift
done

service=${service%-service}
case $service in
    user|listing|wishlist|rating|booking|payment) ;;
    '') usage >&2; exit 2 ;;
    *) die "unknown service '$service' (or it has no migrations)" ;;
esac
[ "$action" != mark ] || [ ${#marks[@]} -gt 0 ] || die '--mark-applied needs file names or "all"'
command -v psql >/dev/null 2>&1 || die 'psql not found on PATH'

dir=$root/$service-service/src/main/resources/db/migration
# One table per service: listing and rating may share a database.
table=public.schema_migrations_$service
prefix=$(printf '%s' "$service" | tr '[:lower:]' '[:upper:]')_DB

# --- Connection -------------------------------------------------------------------------------------------

read_setting() { # NAME -> value from the env file when given, else from the environment
    local value
    if [ -n "$env_file" ]; then
        value=$(sed -n "s/^[[:space:]]*\(export[[:space:]]\{1,\}\)\{0,1\}$1=//p" "$env_file" | tail -n 1)
        value=${value%$'\r'}
        case $value in
            \"*\") value=${value#\"}; value=${value%\"} ;;
            \'*\') value=${value#\'}; value=${value%\'} ;;
        esac
    else
        value=${!1:-}
        value=${value%$'\r'}
    fi
    [ -n "$value" ] || die "$1 is not set"
    printf '%s' "$value"
}

[ -z "$env_file" ] || [ -r "$env_file" ] || die "cannot read $env_file"
jdbc_url=$(read_setting "${prefix}_URL")
PGUSER=$(read_setting "${prefix}_USERNAME")
PGPASSWORD=$(read_setting "${prefix}_PASSWORD")
export PGUSER PGPASSWORD

# Never echo the URL itself in messages: it may carry credentials.
case $jdbc_url in
    jdbc:postgresql://*) ;;
    *) die "${prefix}_URL must start with jdbc:postgresql://" ;;
esac
target=${jdbc_url#jdbc:postgresql://}
query=''
case $target in *\?*) query=${target#*\?}; target=${target%%\?*} ;; esac
case $target in
    *@*) die "${prefix}_URL must not contain user:password@; use ${prefix}_USERNAME and ${prefix}_PASSWORD" ;;
    */?*) ;;
    *) die "${prefix}_URL has no database name" ;;
esac

# Translate the JDBC parameters that libpq knows under some name; the others only concern the Java driver.
params='' ssl='' sslmode=''
IFS='&' read -r -a pairs <<<"$query" || true
for pair in ${pairs[@]+"${pairs[@]}"}; do
    key=${pair%%=*} value=${pair#*=}
    case $key in
        '') ;;
        sslmode) sslmode=$value ;;
        ssl) ssl=$value ;;
        channelBinding|channel_binding) params="$params&channel_binding=$value" ;;
        connectTimeout|connect_timeout) params="$params&connect_timeout=$value" ;;
        sslrootcert|options) params="$params&$key=$value" ;;
        currentSchema)
            [ "$value" = public ] || die 'only currentSchema=public is supported: the SQL files name public.* tables' ;;
        user|password) printf 'note: ignoring "%s" in the URL\n' "$key" >&2 ;;
        *) printf 'note: ignoring JDBC-only parameter "%s"\n' "$key" >&2 ;;
    esac
done
# pgjdbc treats ssl=true without sslmode as verify-full.
if [ -z "$sslmode" ] && { [ "$ssl" = true ] || [[ "&$query&" == *'&ssl&'* ]]; }; then sslmode=verify-full; fi
[ -z "$sslmode" ] || params="$params&sslmode=$sslmode"
uri=postgresql://$target${params:+?${params#&}}

run_psql() { psql -X -w -q -v ON_ERROR_STOP=1 -d "$uri" "$@"; }

# --- Files ------------------------------------------------------------------------------------------------

files=()
while IFS= read -r file; do
    [ -n "$file" ] || continue
    [[ $file =~ ^[A-Za-z0-9_.-]+$ ]] || die "unsupported file name: $file"
    files+=("$file")
done < <(cd "$dir" && ls -1 | grep '\.sql$' | LC_ALL=C sort)
[ ${#files[@]} -gt 0 ] || die "no SQL files in $dir"

contains() { # NEEDLE ITEM...
    local needle=$1 item
    shift
    for item in "$@"; do [ "$item" != "$needle" ] || return 0; done
    return 1
}

printf 'Service %s, database %s, history table %s\n' "$service" "$target" "$table"

# Separate assignments, so a failed connection stops the script instead of looking like "nothing applied".
exists=$(run_psql -At -c "SELECT to_regclass('$table') IS NOT NULL")
exists=${exists%$'\r'}
applied=()
if [ "$exists" = t ]; then
    rows=$(run_psql -At -c "SELECT filename FROM $table ORDER BY filename")
    while IFS= read -r row; do
        row=${row%$'\r'}
        [ -z "$row" ] || applied+=("$row")
    done <<<"$rows"
elif [ "$exists" != f ]; then
    die 'unexpected answer from psql'
fi

pending=()
for file in "${files[@]}"; do
    contains "$file" ${applied[@]+"${applied[@]}"} || pending+=("$file")
done

create_table="CREATE TABLE IF NOT EXISTS $table (
    filename VARCHAR(255) PRIMARY KEY,
    applied_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    run_by_script BOOLEAN NOT NULL
);"

# --- Actions ----------------------------------------------------------------------------------------------

if [ "$action" = mark ]; then
    if [ ${#marks[@]} -eq 1 ] && [ "${marks[0]}" = all ]; then marks=("${files[@]}"); fi
    sql="BEGIN; SET LOCAL client_min_messages = warning; $create_table"
    for file in "${marks[@]}"; do
        contains "$file" "${files[@]}" || die "no such migration: $file"
        sql="$sql
INSERT INTO $table (filename, run_by_script) VALUES ('$file', FALSE) ON CONFLICT (filename) DO NOTHING;"
    done
    run_psql -f - <<<"$sql
COMMIT;"
    printf 'marked  %s\n' "${marks[@]}"
    exit 0
fi

if [ ${#pending[@]} -eq 0 ]; then
    echo 'Nothing pending.'
    exit 0
fi
if [ "$action" = list ]; then
    printf 'pending %s\n' "${pending[@]}"
    [ "$exists" = t ] || echo 'No history yet: if some of these were run by hand, record them with --mark-applied first.'
    echo 'Nothing was changed. Run with --apply to execute them.'
    exit 0
fi

run_psql -f - <<<"SET client_min_messages = warning; $create_table"
for file in "${pending[@]}"; do
    body=$(tr -d '\r' <"$dir/$file")
    record="INSERT INTO $table (filename, run_by_script) VALUES ('$file', TRUE);"
    if grep -Eiq '^[^-]*[[:space:]]CONCURRENTLY([[:space:]]|$)' <<<"$body"; then
        # CREATE INDEX CONCURRENTLY cannot run inside a transaction.
        script="$body
$record"
    else
        # The file and its history row commit together. The file's own BEGIN;/COMMIT; would split them, so drop those.
        body=$(sed -E '/^[[:space:]]*([Bb][Ee][Gg][Ii][Nn]|[Cc][Oo][Mm][Mm][Ii][Tt])[[:space:]]*;[[:space:]]*(--.*)?$/d' <<<"$body")
        script="BEGIN;
SET LOCAL lock_timeout = '10s';
$body
;
$record
COMMIT;"
    fi
    printf 'running %s\n' "$file"
    run_psql -f - <<<"$script" || die "$file failed and was rolled back (unless it uses CONCURRENTLY); later files were not run"
done
printf 'Applied %d file(s).\n' "${#pending[@]}"
