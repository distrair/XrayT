#!/bin/sh
# Debian and RPM invoke this hook on upgrades too.
case "${1:-}" in
    upgrade|failed-upgrade|deconfigure|1) exit 0 ;;
esac
if [ -d /run/systemd/system ]; then
    systemctl disable --now xrayt.service || true
    systemctl stop xrayt.socket || true
fi
rm -f /etc/systemd/system/xrayt.socket /etc/systemd/system/xrayt.service.d/app-routing.conf
