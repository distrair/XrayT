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
(cd ../../../../service && go build -trimpath -o ../desktop/build/xrayt-admin ./admin && go test ./admin)
for format in deb rpm archlinux; do
    printf '%s v%s %s\n' "$format" "$PACKAGE_VERSION" "${LINUX_UPDATE_PUBLIC_KEY:-}" > ../../package-info
    nfpm package -f ../../../packaging/nfpm.yaml -p "$format" -t ../../packages/
done

# Check the actual package payloads without installing them or starting a VPN.
for package in ../../packages/*"${PACKAGE_VERSION}-1"*; do
    case $package in
        *.deb)
            format=deb
            listing=$(ar p "$package" data.tar.gz | bsdtar -tf -)
            info=$(ar p "$package" data.tar.gz | bsdtar -xOf - opt/xrayt/package-info)
            ;;
        *.rpm)
            format=rpm
            listing=$(bsdtar -tf "$package")
            info=$(bsdtar -xOf "$package" /opt/xrayt/package-info)
            ;;
        *.pkg.tar.zst)
            format=archlinux
            listing=$(bsdtar -tf "$package")
            info=$(bsdtar -xOf "$package" ./opt/xrayt/package-info)
            hooks=$(bsdtar -xOf "$package" .INSTALL)
            grep -q 'post_upgrade()' <<< "$hooks" || { echo "Missing Arch upgrade hook" >&2; exit 1; }
            ;;
        *) continue ;;
    esac
    [[ $info == "$format v$PACKAGE_VERSION ${LINUX_UPDATE_PUBLIC_KEY:-}" ]] || {
        echo "Wrong update metadata in $package" >&2
        exit 1
    }
    paths=$(sed -E 's|^\.?/||' <<< "$listing")
    for path in opt/xrayt/{bin/xrayt,libexec/xrayt-admin,package-info,install.sh,lib/xrayt.jar,lib/xrayt-picker,lib/libXray.so,xrayt-service,xrayt-core,libexec/resolvectl,xrayt.socket,app-routing.conf,ic_launcher.png} \
        usr/lib/systemd/system/xrayt.service usr/share/{applications/xrayt.desktop,polkit-1/rules.d/49-xrayt-resolved.rules}; do
        grep -Fxq "$path" <<< "$paths" || { echo "Missing $path in $package" >&2; exit 1; }
    done
done
