#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../desktop/build/install/xrayt"
export PACKAGE_VERSION=${1#v}
[[ $PACKAGE_VERSION =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "Expected vMAJOR.MINOR.PATCH" >&2; exit 1; }
case $(uname -m) in
    x86_64) export PACKAGE_ARCH=amd64 ;;
    aarch64) export PACKAGE_ARCH=arm64 ;;
    *) echo "Unsupported CPU" >&2; exit 1 ;;
esac
./install.sh --check
mkdir -p ../../packages
for format in deb rpm archlinux; do
    nfpm package -f ../../../packaging/nfpm.yaml -p "$format" -t ../../packages/
done

# Check the actual package payloads without installing them or starting a VPN.
for package in ../../packages/*"${PACKAGE_VERSION}-1"*; do
    case $package in
        *.deb) listing=$(ar p "$package" data.tar.gz | bsdtar -tf -) ;;
        *.rpm|*.pkg.tar.zst) listing=$(bsdtar -tf "$package") ;;
        *) continue ;;
    esac
    paths=$(sed -E 's|^\.?/||' <<< "$listing")
    for path in opt/xrayt/{bin/xrayt,install.sh,lib/xrayt.jar,lib/libXray.so,xrayt-service,libexec/resolvectl,xrayt.socket,app-routing.conf,ic_launcher.png} \
        usr/lib/systemd/system/xrayt.service usr/share/{applications/xrayt.desktop,polkit-1/rules.d/49-xrayt-resolved.rules}; do
        grep -Fxq "$path" <<< "$paths" || { echo "Missing $path in $package" >&2; exit 1; }
    done
done
