#!/bin/sh
if [ -d /run/systemd/system ]; then
    systemctl daemon-reload
    if [ -f /etc/systemd/system/xrayt.socket ]; then systemctl try-restart xrayt.service; fi
fi
if [ ! -f /etc/systemd/system/xrayt.socket ]; then
    echo "Open XrayT from your desktop account to set up VPN control."
fi
