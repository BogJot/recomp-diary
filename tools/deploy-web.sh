#!/usr/bin/env bash
# Copies the app's web UI into a checkout of BogJot/recomp-diary-web (GitHub Pages) and pushes it.
# Usage: tools/deploy-web.sh /path/to/recomp-diary-web
set -euo pipefail
src="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/assets/www"
dst="${1:?path to the recomp-diary-web checkout}"
find "$dst" -mindepth 1 -maxdepth 1 ! -name .git ! -name README.md -exec rm -rf {} +
cp -R "$src/." "$dst/"
touch "$dst/.nojekyll"
cd "$dst"
git add -A
if git diff --cached --quiet; then echo "nothing to deploy"; exit 0; fi
git commit -q -m "Deploy $(cd "$src" && git rev-parse --short HEAD)

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_012AY2hPrhG6qTiFu4A2wErx"
git push -q -u origin HEAD:main
echo "deployed"
