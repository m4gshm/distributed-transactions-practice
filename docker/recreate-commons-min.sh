#!/usr/bin/env sh

set -e

podman compose -f ./docker-compose-commons-min.yaml down
podman volume rm -f distributed-transactions-practice_db-data 2>/dev/null || true
podman compose -f ./docker-compose-commons-min.yaml up -d
