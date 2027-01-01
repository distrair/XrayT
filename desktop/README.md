# XrayT for Linux (experimental)

XrayT uses a Compose Desktop window and a Go service supervising a C launcher (`xrayt-core`) that loads the bundled XTLS/libXray library for VPN connections. The launcher runs in a separate process so libXray supplies its only Go runtime. The desktop app uses the same library for ping tests. Closing the window leaves the tunnel running. One local account controls a **machine-wide** connection. Try it on a machine with local console access first. Live route restoration, DNS, uplink changes and per-process attribution still need testing. There is no kill switch.

Below 720 dp wide, the window shows one screen at a time with **Connect**, **Subscriptions** and **Apps** in the bottom bar. Widen the window to bring back the two-pane layout.

## Build and preview

Install JDK 17 with desktop support, Go 1.22 or newer with cgo, a C compiler and libc development headers, json-c development headers (`libjson-c-dev` on Debian), curl, unzip, tar and a Linux desktop with fonts. From the repository root run

```sh
./scripts/build-linux.sh
desktop/build/install/xrayt/bin/xrayt
```

The standalone Gradle project uses the repository wrapper without loading the Android plugin. The build downloads the pinned libXray archive for the host CPU, checks its SHA-256, runs tests and writes `desktop/build/xrayt-linux-{x64,arm64}.tar.gz`. Only x64 has been built locally. The archive needs Java 17, the json-c runtime and a graphical session. Before service installation you can manage profiles, use QR codes and ping servers.

### AndroidX download errors

Compose Desktop uses AndroidX libraries even on Linux. Gradle can fall back to Aliyun's Google Maven mirror for `androidx.*` modules. If `dl.google.com` is blocked or Gradle cached a missing dependency, skip Google Maven and refresh the dependency cache for this build.

```sh
./scripts/build-linux.sh -PandroidxMirrorOnly --refresh-dependencies
```

Maven Central remains enabled. The mirror setting applies only to the standalone desktop build.

## File dialogs

Imports, JSON exports and executable selection use the XDG desktop portal. Install `xdg-desktop-portal` and a FileChooser backend for your desktop to use its native dialogs. The bundled `xrayt-picker` helper runs in the desktop session as your user, separately from the JVM and VPN service. If the helper or portal is unavailable, the app uses Swing. Cancelling a dialog leaves the selection unchanged.

## Native Linux packages

The release workflow builds the Android APK and Linux packages together for each version tag. The **Linux desktop** workflow also runs independently for testing. Without a tag it uses version `0.0.<run number>`. Both workflows currently build Linux packages for x64 only. ARM64 builds are paused while we investigate a Skiko loading failure on the hosted runner.

Download one matching package from the release. Replace the sample version with the release version.

| System | x64 install command |
| --- | --- |
| Debian / Ubuntu | `sudo apt install ./xrayt_3.3.3-1_amd64.deb` |
| Fedora | `sudo dnf install ./xrayt-3.3.3-1.x86_64.rpm` |
| Arch Linux | `sudo pacman -U ./xrayt-3.3.3-1-x86_64.pkg.tar.zst` |

Before switching from the archive installer, follow the manual removal steps below to avoid file conflicts. Keep your user profiles. The packages require a graphical Java 17+ runtime, a Polkit authentication agent and the service prerequisites below.

Open XrayT from the desktop account that will control the VPN. The setup dialog opens automatically on first launch. Choose **Set up** and approve the administrator prompt. If you choose **Later**, retry from **Settings → Set up VPN service** or reopen XrayT. The Settings action disappears once configured. It returns if the installed routing permissions are outdated or you select apps while routing is disabled. To reopen setup manually, run `/opt/xrayt/bin/xrayt --setup`. Setup enables the service at boot and restricts control to this account. It refuses to take over another account’s socket. App routing is enabled by default. Uncheck **Enable app routing** during setup to skip the extra process permissions described below.

### Upgrading

For an existing native installation that predates graphical setup, install the first signed release over the old package using the same package manager. Keep the existing socket, settings and startup profile. Reopen XrayT. No repeat setup is needed if the service was configured already.

For subsequent signed releases choose **Update** when prompted or check in **Settings → Updates**. The app selects the installed package format, downloads the file and verifies the release digest and Ed25519 signature. After Polkit approval the helper verifies a private copy and invokes apt-get, dnf or pacman. The package hook restarts the running service, interrupting any active VPN connection. Choose **Restart** to reopen the app. A configured startup profile can reconnect as the service starts. Archives and local packages built without a verification key use manual installation.

Before uninstalling with the package manager, disable both startup options and disconnect. Private data is retained.

### Building and signing

Run `./scripts/build-linux.sh` first, then `./scripts/package-linux.sh v3.3.3` with nFPM 2.41.3, GNU ar and bsdtar on PATH. Packages go to `desktop/build/packages/`.

Before the first signed release, create a dedicated Ed25519 private key using OpenSSL 3 and store its PEM contents as the GitHub Actions secret `LINUX_UPDATE_KEY`. For example, run these commands from a trusted maintainer machine with GitHub CLI access. Keep the key backed up outside the checkout.

```sh
umask 077
openssl genpkey -algorithm ED25519 -out "$HOME/xrayt-linux-update.pem"
gh secret set LINUX_UPDATE_KEY --repo distrair/XrayT < "$HOME/xrayt-linux-update.pem"
```

Generate this key **once**. Replacing it breaks the update chain for installed packages. The release workflow embeds only the public key in each native package and publishes a detached `.sig` over the SHA-256 checksum line including the exact filename. The combined release workflow requires the secret. Pull requests and standalone Linux builds have no access to the private key.

## Connect

Use a systemd host with /dev/net/tun, systemd-resolved managing system DNS, /usr/bin/resolvectl and polkit. The Linux build tests configurations against the library pinned in `libxray.version` alongside Android. The controller downloads its own Geo files. You can leave any distribution-provided copies installed.

For a manual installation from source, run these commands from the repository root as the account that should control the VPN. The first command checks the package files without changing the system.

```sh
./desktop/install.sh --check
sudo ./desktop/install.sh
/opt/xrayt/bin/xrayt
```

For the archive, extract the entire directory tree and run from the directory containing the archive.

```sh
tar -xzf xrayt-linux-x64.tar.gz
./xrayt/install.sh --check
sudo ./xrayt/install.sh
/opt/xrayt/bin/xrayt
```

If the check reports a missing `bin/xrayt`, rebuild or re-extract the full archive. The launcher is generated by Gradle and is absent from a fresh checkout. Installation starts the controller and enables it at boot. Updates stop any existing connection. The desktop launcher is installed in /usr/share/applications. Run the UI without sudo.

1. Click **+** and choose **Add subscription**. Enter the URL, optionally set request headers under **Advanced settings**, then click **Save** and **Update** on its tab. For local profiles, use **Import Xray URI** to paste links (one per line). For Xray JSON, choose **Import JSON file**. Use trusted providers. **Ping all** requests Google's generate_204 URL through each profile.
2. Select a profile and click **Connect**. The status tracks the Xray process and TUN interface. Check connectivity and DNS separately.
3. Open the gear to enable **Connect on system startup**. The service saves the last successfully connected profile and its app rules for the next service start. If there has been no connection since the service started, enabling uses the current selection. Each successful connection updates the saved copy. Selecting, editing, updating or deleting profiles leaves it unchanged. Disable startup to remove the saved copy. Disconnecting affects the live connection only. **Open XrayT at login** controls the graphical launcher separately. Both options default off.

Profiles and credentials are stored in plaintext in the user's private XDG configuration file (normally ~/.config/xrayt/profiles.json). The optional startup copy lives in the service's private /var/lib/xrayt/startup.json. The service uses a dynamic account and a systemd socket at /run/xrayt.sock restricted to the installing UID. All programs running as that user can control the VPN.

The installer adds `/etc/polkit-1/rules.d/49-xrayt-resolved.rules` so the XrayT system service can set DNS servers, domains and default-route status and revert those settings on `xrayt0` only. This requires polkit to expose the system unit and its NoNewPrivileges flag, and systemd-resolved to supply the interface name. If these details are unavailable the rule grants nothing. DNS setup failures stop the connection. The service passes the resolver error to the connection panel when available.

## Geo files

On first start the service downloads geoip.dat and geosite.dat from the same [Loyalsoldier releases](https://github.com/Loyalsoldier/v2ray-rules-dat/releases) as Android. It keeps its own copies in `/var/lib/xrayt/geo/`. Both files must come from the same release and pass SHA-256 verification before either becomes active.

Use **Update** below App routing to refresh manually. **Auto-update daily** defaults on, persists across restarts and runs while the window is closed. Automatic updates run 24 hours after the last success and retry after an hour on failure. Turning off automatic updates leaves the files in place and lets an in-progress download finish.

Wait for the first successful update before connecting a profile that needs Geo rules. Until then, Xray uses its own default asset lookup. Updates keep the previous pair on failure. Reconnect to use new files in an active tunnel.

## Routing and scope

A subscription update that returns no proxy profiles leaves the previous profiles in place. If an Xray profile lists direct, blocking or DNS outbounds before its first proxy, XrayT puts the first proxy first for connections and ping tests. Traffic unmatched by explicit routing rules then uses that proxy, even if the original default was to block it. Saved and exported JSON retains the original order.

XrayT replaces inbound listeners, logging and DNS, and passes supported outbounds, routing rules and their `observatory` or `burstObservatory` health checks through to Xray. Hysteria 2 profiles can use `finalmask` with Salamander and QUIC parameters. Subscription scripts are blocked. If a balancer was saved for startup with an older Linux build, reconnect to the profile to include its health checks.

Standard external Geo references such as `ext:geosite.dat:google` and `ext:geoip.dat:private` use the service-managed datasets once downloaded. Other external files, custom interfaces and unsupported protocols may fail validation. If a subscription fails, the service identifies the routing section or one-based outbound number without displaying credentials. Native TUN uses xrayt0, IPv4 and IPv6 split default routes and automatic outbound interface selection. DNS is sent to Xray via systemd-resolved with Cloudflare 1.1.1.1 and 1.0.0.1 upstreams. More specific routes, including LAN routes, can bypass the tunnel. There is no fallback for other resolver managers.

**Experimental app routing** is enabled by default during graphical setup and when running `install.sh`. Xray reads `/proc/PID/fd` and `/proc/PID/exe` across user boundaries. The service and core use `CAP_DAC_READ_SEARCH` to list file descriptors and `CAP_SYS_PTRACE` to read socket and executable links. These permissions can expose private process data and bypass ordinary file read permissions. The systemd unit retains home directory protection and blocks debugging calls and `open_by_handle_at`.

Native package upgrades preserve the existing configuration. If your existing setup grants only `CAP_SYS_PTRACE`, repeat setup before reconnecting with selected apps. For a native package, open **Settings → Set up VPN service**, leave **Enable app routing** checked and approve setup. For an archive, rerun `sudo ./install.sh` from the extracted directory. The explicit `--app-routing` flag still works. Setup restarts the service and interrupts active connections.

To disable app routing, clear app selections and refresh or disable any saved startup profile that uses them. For a native package, run `/opt/xrayt/bin/xrayt --setup` and uncheck **Enable app routing**. Alternatively, run `sudo ./install.sh --no-app-routing` from the extracted archive. Pass that flag on subsequent archive installs to keep process lookup disabled.

App routing lists executable paths from desktop entries. Use **Add executable** for helpers and launchers that do not identify the actual binary. Reconnect to apply changes. With no selections the profile decides routing. **Bypass** sends selected apps directly and lets other apps follow the profile’s rules. **Proxy** sends selected apps to the first outbound and all other apps directly. Failed process lookups count as unmatched. DNS interception takes precedence. Do not rely on these rules for isolation.

## Checks and removal

If Xray fails to start or exits unexpectedly, the connection panel keeps the last error available for selection and copying. When Xray provides no diagnostic, the controller shows the exit status or signal if available. A successful start or intentional disconnect clears the error. The controller keeps a bounded diagnostic in memory and masks common credentials. Review messages for private details before sharing them.

Use `systemctl status xrayt.service xrayt.socket` and `journalctl -u xrayt.service` to troubleshoot. Compare `ip route`, `ip -6 route` and `resolvectl status` before connecting, while connected and after disconnecting. Check both address families, LAN access, DNS, an invalid profile, restart recovery, and a selected and unselected program over TCP and UDP.

Disable both startup preferences and disconnect before removing the installation. Stop and disable the service with `sudo systemctl disable --now xrayt.service`, then stop xrayt.socket. Remove the installed xrayt.service, xrayt.socket and optional app-routing.conf under /etc/systemd/system, /etc/polkit-1/rules.d/49-xrayt-resolved.rules, /opt/xrayt and /usr/share/applications/xrayt.desktop. Run `sudo systemctl daemon-reload`. Remove the private profile data separately if no longer needed.
