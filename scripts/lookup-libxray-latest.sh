#!/usr/bin/env bash
# Manual helper. Prints the current XTLS/libXray release tag.
# The release workflow does not run this. It uses libxray.version.
set -eu

XRAY_TAG=$(curl -sIL https://github.com/XTLS/libXray/releases/latest | grep -i '^location:' | head -n1 | sed 's/.*\///' | tr -d '\r\n')
if [ -z "$XRAY_TAG" ]; then
  XRAY_TAG=$(curl -sSL -H "User-Agent: GitHubActions" https://api.github.com/repos/XTLS/libXray/releases/latest | grep -o '"tag_name": *"[^"]*"' | head -n1 | cut -d'"' -f4)
fi
if [ -z "$XRAY_TAG" ]; then
  echo "could not resolve the latest libXray tag" >&2
  exit 1
fi
printf '%s\n' "$XRAY_TAG"
