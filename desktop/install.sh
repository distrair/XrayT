#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$(realpath -- "$0")")"
# The source checkout keeps Gradle's distribution below desktop/build.
if [[ -f build.gradle.kts && -d build/install/xrayt ]]; then
    cd build/install/xrayt
fi

files=(bin/xrayt lib/xrayt.jar lib/xrayt-picker lib/libXray.so xrayt-service xrayt-core ic_launcher.png xrayt.socket app-routing.conf)
if [[ $PWD == /opt/xrayt ]]; then
    files+=(libexec/resolvectl /usr/lib/systemd/system/xrayt.service /usr/share/applications/xrayt.desktop /usr/share/polkit-1/rules.d/49-xrayt-resolved.rules)
else
    files+=(xrayt.desktop xrayt.service 49-xrayt-resolved.rules resolvectl)
fi
for file in "${files[@]}"; do
    if [[ ! -s $file ]]; then
        echo "Incomplete XrayT package. Missing $PWD/$file" >&2
        echo "Run ./scripts/build-linux.sh from the repository root, or extract the entire Linux archive." >&2
        exit 1
    fi
done
case "$*" in
    --check)
        echo "XrayT package files found in $PWD"
        exit 0 ;;
    ""|--app-routing) routing=yes ;;
    --no-app-routing) routing=no ;;
    *) echo "Usage: $0 [--check|--app-routing|--no-app-routing]" >&2; exit 1 ;;
esac

uid=${SUDO_UID:-}
if [[ $EUID != 0 || ! $uid =~ ^[1-9][0-9]*$ ]]; then
    echo "Run sudo ./install.sh from the desktop account that will control XrayT." >&2
    exit 1
fi
test -c /dev/net/tun || { echo "Enable /dev/net/tun first." >&2; exit 1; }
test -x /usr/bin/resolvectl || { echo "Install resolvectl first." >&2; exit 1; }
command -v pkcheck >/dev/null || { echo "Install polkit to authorize per-link DNS changes." >&2; exit 1; }
systemctl is-active --quiet systemd-resolved || { echo "Configure systemd-resolved first." >&2; exit 1; }
unit=/etc/systemd/system
if [[ -f $unit/xrayt.socket ]] && ! grep -Fxq "SocketUser=$uid" "$unit/xrayt.socket"; then
    echo "Another account owns XrayT. Remove the old installation and startup profile first." >&2
    exit 1
fi
if [[ -f $unit/xrayt.socket ]]; then systemctl stop xrayt.socket xrayt.service; fi
if [[ $PWD != /opt/xrayt ]]; then
    install -d /opt/xrayt/{bin,lib}
    install -m755 bin/xrayt /opt/xrayt/bin/
    install -m755 lib/xrayt-picker /opt/xrayt/lib/
    install -m644 lib/*.jar lib/libXray.so /opt/xrayt/lib/
    install -m755 xrayt-service xrayt-core /opt/xrayt/
    install -m644 ic_launcher.png /opt/xrayt/
    install -Dm755 resolvectl /opt/xrayt/libexec/resolvectl
    install -Dm644 49-xrayt-resolved.rules /etc/polkit-1/rules.d/49-xrayt-resolved.rules
    install -Dm644 xrayt.desktop /usr/share/applications/xrayt.desktop
    install -m644 xrayt.service "$unit/"
fi
sed "s/@UID@/$uid/" xrayt.socket > "$unit/xrayt.socket"
dropin="$unit/xrayt.service.d/app-routing.conf"
if [[ $routing == yes ]]; then
    echo "App routing enables cross-user process inspection and file read access (CAP_SYS_PTRACE, CAP_DAC_READ_SEARCH)."
    install -Dm644 app-routing.conf "$dropin"
else
    rm -f -- "$dropin"
fi
systemctl daemon-reload
systemctl enable --now xrayt.service
