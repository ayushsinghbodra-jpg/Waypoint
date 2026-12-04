#!/usr/bin/env bash
# Creates the secret files docker-compose.prod.yml mounts. Safe to re-run: existing files are kept.
# The file names are the Spring property names, which Spring's configtree import maps 1:1.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p secrets
umask 077

make() {
  local file="secrets/$1"
  if [ -s "$file" ]; then
    echo "kept    $file"
  else
    openssl rand -base64 33 | tr -d '\n=/+' | cut -c1-40 > "$file"
    echo "created $file"
  fi
}

make spring.datasource.password   # also used as the Postgres password
make short-server.hash-id-salt
make grafana-admin-password
chmod 0444 secrets/*              # the non-root container user must be able to read them; the directory is not world-listable
chmod 0711 secrets
