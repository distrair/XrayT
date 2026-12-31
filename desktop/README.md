# XrayT for Linux (experimental)

XrayT uses a Compose Desktop window and a Go service supervising the system Xray executable. Closing the window leaves the tunnel running. One local account controls a **machine-wide** connection. Try it on a machine with local console access first. Live route restoration, DNS, uplink changes and per-process attribution still need testing. There is no kill switch.

## Build and preview

Install JDK 17 with desktop support, Go 1.22 or newer, curl, unzip, tar and a Linux desktop with fonts. From the repository root run

```sh
./scripts/build-linux.sh
desktop/build/install/xrayt/bin/xrayt
```

The standalone Gradle project uses the repository wrapper without loading the Android plugin. The build downloads the pinned libXray archive for the host CPU, checks its SHA-256, runs tests and writes `desktop/build/xrayt-linux-{x64,arm64}.tar.gz`. Only x64 has been built locally. The package needs Java 17 and a graphical session. Before service installation you can manage profiles, use QR codes and ping servers.

## Connect

Use a systemd host with /dev/net/tun, systemd-resolved 240+ managing system DNS, resolvectl, and Xray-core at /usr/bin/xray. Use Xray 26.12.22, the version used for config checks. Install geoip.dat and geosite.dat through your distribution for profiles using Geo rules. The controller does not download Geo files.

From the repository root, as the account that should control the VPN, run

```sh
cd desktop/build/install/xrayt
sudo ./install.sh
./bin/xrayt
```

For the archive, extract it and run the last two commands from its xrayt directory. Installation starts the controller and enables it at boot. Updates stop any existing connection. The desktop launcher is installed in /usr/share/applications. Run the UI without sudo.

1. Click **Add profiles** or **+** and paste a subscription URL, share links or Xray JSON. Use trusted providers. **Ping all** requests Google's generate_204 URL through each profile.
2. Select a profile and click **Connect**. The status tracks the Xray process and TUN interface. Check connectivity and DNS separately.
3. Open the gear to enable **Connect on system startup**. This saves an independent snapshot of the selection and app rules for the next service start. After edits, subscription updates or deletions, replace or disable the snapshot explicitly. Disconnecting affects the live connection only. **Open XrayT at login** controls the graphical launcher separately. Both options default off.

Profiles and credentials are stored in plaintext in the user's private XDG configuration file (normally ~/.config/xrayt/profiles.json). The optional startup copy lives in the service's private /var/lib/xrayt/startup.json. The service uses a dynamic account and a systemd socket at /run/xrayt.sock restricted to the installing UID. All programs running as that user can control the VPN.

## Routing and scope

XrayT replaces inbound listeners, logging and DNS, and passes supported outbounds and routing rules through to Xray. Configs requiring external files, custom interfaces or unsupported protocols may fail. Native TUN uses xrayt0, IPv4 and IPv6 split default routes and automatic outbound interface selection. DNS is sent to Xray via systemd-resolved with Cloudflare 1.1.1.1 and 1.0.0.1 upstreams. More specific routes, including LAN routes, can bypass the tunnel. There is no fallback for other resolver managers.

**Experimental app routing** requires installing with `sudo ./install.sh --app-routing`. Xray reads /proc/PID/fd and /proc/PID/exe across user boundaries. This option grants the service and core CAP_SYS_PTRACE, a sensitive permission that can expose other processes' private data. The optional unit blocks debugging system calls but retains broad /proc access. Leave this option off unless you accept that exposure. Regular updates preserve an existing drop-in. To revoke it, clear app selections and replace or disable startup settings, remove /etc/systemd/system/xrayt.service.d/app-routing.conf, then reload systemd and restart the service.

App routing lists executable paths from desktop entries. Use **Add executable** for helpers and launchers that do not identify the actual binary. Reconnect to apply changes. With no selections the profile decides routing. **Bypass selected** sends matches direct. **Proxy selected** sends matches to the first outbound and all other apps direct. Failed process lookups count as unmatched. DNS interception takes precedence. Do not rely on these rules for isolation.

## Checks and removal

Use `systemctl status xrayt.service xrayt.socket` and `journalctl -u xrayt.service` to troubleshoot. Compare `ip route`, `ip -6 route` and `resolvectl status` before connecting, while connected and after disconnecting. Check both address families, LAN access, DNS, an invalid profile, restart recovery, and a selected and unselected program over TCP and UDP.

Disable both startup preferences and disconnect before removing the installation. Stop and disable the service with `sudo systemctl disable --now xrayt.service`, then stop xrayt.socket. Remove the installed xrayt.service, xrayt.socket and optional app-routing.conf under /etc/systemd/system, /opt/xrayt and /usr/share/applications/xrayt.desktop. Run `sudo systemctl daemon-reload`. Remove the private profile data separately if no longer needed.
