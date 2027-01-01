#!/usr/bin/env bash
# LINUX_UPDATE_KEY is a PEM Ed25519 key held only by the release workflow.
set -euo pipefail
: "${LINUX_UPDATE_KEY:?Set the LINUX_UPDATE_KEY release secret}"
umask 077
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
printf '%s\n' "$LINUX_UPDATE_KEY" > "$work/key"
unset LINUX_UPDATE_KEY
openssl pkey -in "$work/key" -pubout -outform DER -out "$work/pub"
public=$(openssl base64 -A -in "$work/pub")
[[ $public == MCowBQYDK2VwAyEA* && ${#public} == 60 ]] || { echo "Expected an Ed25519 key" >&2; exit 1; }
if [[ ${1:-} == --public ]]; then
    echo "$public"
    exit
fi
[[ $public == "$LINUX_UPDATE_PUBLIC_KEY" ]] || { echo "Linux signing key changed during build" >&2; exit 1; }
cd "$1"
for file in *.deb *.rpm *.pkg.tar.zst; do
    sha256sum "$file" > "$work/message"
    openssl pkeyutl -sign -inkey "$work/key" -rawin -in "$work/message" -out "$file.sig"
    openssl pkeyutl -verify -pubin -keyform DER -inkey "$work/pub" -rawin -in "$work/message" -sigfile "$file.sig"
done
