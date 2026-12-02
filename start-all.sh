#!/bin/sh
# MNP Management System - build and start the combined API + website server.
# Usage: sh start-all.sh
set -e
cd "$(dirname "$0")/backend"

if [ ! -f "lib/mysql-connector-j-8.4.0.jar" ]; then
  echo "[ERROR] lib/mysql-connector-j-8.4.0.jar not found."
  exit 1
fi

mkdir -p classes
echo "[1/2] Compiling..."
javac -encoding UTF-8 -cp "lib/mysql-connector-j-8.4.0.jar:." -d classes *.java

echo "[2/2] Starting server (website + API on one port)..."
exec java -cp "classes:lib/mysql-connector-j-8.4.0.jar" MnpApplication "${PORT:-8080}" ..
