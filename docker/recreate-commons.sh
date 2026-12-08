#!/usr/bin/env sh

set -e

podman compose -f ./docker-compose-commons.yaml down
podman volume rm -f distributed-transactions-practice_db-data
podman compose -f ./docker-compose-commons.yaml up -d
