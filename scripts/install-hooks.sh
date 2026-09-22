#!/usr/bin/env bash
# One-time setup: point git at the repo-local hooks directory.
set -euo pipefail
git config core.hooksPath .githooks
echo "core.hooksPath -> $(git config core.hooksPath)"
