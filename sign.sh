#!/usr/bin/env bash
# Compatibility entry point. Publishing always requires an explicit flag.
exec "$(dirname "$0")/release.sh" "$@"
