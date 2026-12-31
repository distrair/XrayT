#!/bin/sh
if [ -d /run/systemd/system ]; then
    systemctl daemon-reload
    if [ -f /etc/systemd/system/xrayt.socket ]; then systemctl try-restart xrayt.service; fi
fi
if [ ! -f /etc/systemd/system/xrayt.socket ]; then
    echo "To enable VPN control, run sudo /opt/xrayt/install.sh from your desktop account."
fi
