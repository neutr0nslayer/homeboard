#!/usr/bin/env bash
set -euo pipefail
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC_DIR="$ROOT_DIR/web/dist"
DEST_DIR="$ROOT_DIR/android/app/src/main/assets/web"

if [ ! -d "$SRC_DIR" ]; then
  echo "web/dist does not exist. Run scripts/build-web.sh first." >&2
  exit 1
fi

rm -rf "$DEST_DIR"
mkdir -p "$DEST_DIR"
cp -R "$SRC_DIR"/. "$DEST_DIR"/
echo "Copied web build to $DEST_DIR"
