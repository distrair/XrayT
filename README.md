# XrayT – Xray-core client

[Linux desktop build and installation](desktop/README.md) · Android instructions below

> [!CAUTION]
> # **THIS IS EXTREMLY VIBE CODED, USE AT YOUR RISK, I DO NOT KNOW WHAT THE FUCK DID CLAUDE, GEMINI, CHATGPT AND GROK WROTE HERE, IT WORKS FOR ME, IT MIGHT BE NOT FOR YOU**

the xray core used here is from https://github.com/XTLS/libXray/
1. install that `jdk17-openjdk gradle` idk what it will be on your system i compiled it on arch **btw**
2. then do `archlinux-java set java-17-openjdk`
3. this one is from aur `android-sdk-cmdline-tools-latest`
1. download the libXray.aar from that one repo above me and put it in `app/libs/`
to update just replace it with the new one
1. you dont need to download the .dat files, they are autoupdated daily (this is what claude told me)
2. then just compile it with the noted command below

## App updates

Release builds check GitHub for a newer stable XrayT version when you open the app. In **Settings → Updates** you can disable startup checks or check manually. Development builds only check manually. Downloads start when you choose a file and are verified against the release size and SHA-256 digest.

Android and Linux download large updates over up to four connections. Progress shows the transfer speed and estimated time remaining. Temporary network failures retry up to three times. If interrupted, select the same update again to resume saved parts. Servers without byte-range support use a single connection and restart interrupted downloads from the beginning.

On Android, tap **Install** and approve the system prompt. Android may first ask you to allow installs from XrayT. The APK must have the same package and signing identity and a higher version code. A debug installation usually has a different signature.

On Linux, signed native packages choose the matching update automatically. Click **Update**, approve the administrator prompt and restart XrayT. The VPN service restarts during the upgrade. For first-time setup, upgrades from older versions and manual archive installs, see the [Linux installation instructions](desktop/README.md).

some features are
- hwid support (just type some random bullshit in the text field)
- **removes `inbounds` if imported subsctiption has it (useful if you use russian apps that scans for localhost open ports)**
- **tunnel only, it does not have hev-socks5 and it will not have it why the fuck you should use it on android xray literally has tun support you dumbfuck**
- per app split tunneling
- autoupdating .dat files
- pure kotlin (you can verify it by looking at the right part of your lcd or oled or crt screen)
- pure jetpack compose (⚡lightning fast⚡)

Launcher icon: Xray-core logo by XTLS, sourced from [Wikimedia Commons](https://commons.wikimedia.org/wiki/File:Xray-core_icon.png); licensed under [MPL 2.0](https://www.mozilla.org/en-US/MPL/2.0/).

note to self, this is how you compile the release project you fucking dumbass: `./gradlew clean assembleRelease`
note to self, this is how you compile a release with a proper versioning, fuckface: `./gradlew assembleRelease -PappVersionCode=44 -PappVersionName=v<VERSION>`
another note to dumbass self for updating if there's a core update 
pc:
```
rtk git tag v3.1.2 HEAD
rtk git push origin v3.1.2
```
web: create a draft release -> create a tag with new version -> target to main -> publish release | workflow will start automatically

## pinning libXray

release builds download one libXray zip. the tag, asset name, and SHA-256 live in `libxray.version`. the workflow checks that hash and stops if it does not match. it does not look up the latest release, so two builds of the same XrayT tag get the same libXray bytes.

`scripts/lookup-libxray-latest.sh` only prints the current upstream tag. the release workflow does not run it.

to point a release at a newer libXray:

1. `./scripts/lookup-libxray-latest.sh`
2. download `https://github.com/XTLS/libXray/releases/download/<tag>/libxray-android.zip`
3. `sha256sum libxray-android.zip`
4. set `version`, `asset`, and `sha256` in `libxray.version`
5. commit `libxray.version` before you tag the XrayT release

local builds still use whatever `libXray.aar` you put in `app/libs/`.

## signing for releases

create a **local** file`signing.properties`

```properties
storeFile=XrayT-release.p12
storePassword=YOUR_KEYSTORE_PASSWORD
keyAlias=xrayt-release
keyPassword=YOUR_KEY_PASSWORD
```

after that, run `./gradlew assembleRelease`.

for compiling using github actions go to **Settings → Secrets and variables → Actions**:

- `ANDROID_KEYSTORE_BASE64`: output of `base64 -w0 XrayT-release.p12`
- `ANDROID_KEYSTORE_PASSWORD`: keystore password
- `ANDROID_KEY_ALIAS`: `xrayt-release`
- `ANDROID_KEY_PASSWORD`: private key password
