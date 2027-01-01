#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
case $(uname -m) in
    x86_64) arch=x64 ;;
    aarch64) arch=arm64 ;;
    *) echo "Unsupported CPU" >&2; exit 1 ;;
esac
version=$(sed -n 's/^version=//p' libxray.version)
sha=$(sed -n "s/^linux_${arch}_sha256=//p" libxray.version)
dir=desktop/build/native
mkdir -p "$dir"
archive=$dir/libxray-$version-$arch.zip
if [[ ! -f $archive ]]; then
    curl -fLSs --retry 3 "https://github.com/XTLS/libXray/releases/download/$version/libxray-linux-$arch.zip" -o "$archive.part"
    mv "$archive.part" "$archive"
fi
echo "$sha  $archive" | sha256sum -c -
unzip -jo "$archive" '*/libXray.so' -d "$dir"
./gradlew -p desktop test installDist "$@"
out=desktop/build/install/xrayt
"${CC:-cc}" -std=c11 -O2 -Wall -Wextra -Werror -fstack-protector-strong -D_FORTIFY_SOURCE=2 \
    -o "$out/xrayt-core" service/launcher/core.c -ljson-c -ldl -pthread
(cd service && go build -trimpath -o "../$out/xrayt-service" . &&
    go build -trimpath -ldflags="-s -w" -o "../$out/lib/xrayt-picker" ./picker &&
    XRAYT_TEST_SERVICE="$PWD/../$out/xrayt-service" go test -count=1 ./...)
install -m644 service/49-xrayt-resolved.rules service/app-routing.conf service/xrayt.{service,socket} desktop/xrayt.desktop desktop/README.md "$out/"
install -m755 service/resolvectl desktop/install.sh "$out/"
"$out/install.sh" --check
tar -C desktop/build/install -czf "desktop/build/xrayt-linux-$arch.tar.gz" xrayt
