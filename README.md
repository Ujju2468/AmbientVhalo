# HALO — Ambient light for Android TV / Google TV

Reads the screen and streams edge colours to your ESP32 + WLED strip at 60 fps over UDP. No AndroidX, no ads, ~1 MB.

## 1. Get the APK (pick one)
**A. GitHub (no Android Studio):** create a repo, push this folder → *Actions* tab → latest run → *Artifacts* → **HALO-apk**.
**B. Android Studio:** open folder → let Gradle sync → *Build ▸ Build APK(s)* (or `./gradlew assembleRelease`) → `app/build/outputs/apk/release/app-release.apk`.

## 2. Install on the TV
**Method 1 — ADB from a PC (recommended; also needed for auto-start)**
1. TV: *Settings ▸ Device Preferences ▸ About* → press **Build** 7× → back → *Developer options* → turn on **USB debugging** (and **Wireless/Network debugging** if listed).
2. PC: download Google *SDK Platform-Tools*, unzip, open a terminal in that folder. TV and PC on the same Wi-Fi/LAN.
3. Connect:
   - TV offers *Wireless debugging with pairing code*: `adb pair <TV-IP>:<pair-port>` (enter code), then `adb connect <TV-IP>:<port>`
   - otherwise: `adb connect <TV-IP>:5555` and tick **Always allow** on the TV prompt.
4. `adb install -r app-release.apk`
5. One-time permissions (copy all):
```
adb shell appops set com.halo.ambient PROJECT_MEDIA allow
adb shell appops set com.halo.ambient SYSTEM_ALERT_WINDOW allow
adb shell dumpsys deviceidle whitelist +com.halo.ambient
adb shell device_config put privacy media_projection_indicators_enabled false
```
6. Open **HALO** from the TV's *Apps* row. (Reinstalling clears the permissions: run step 5 again.)

**Method 2 — No PC:** install **Downloader** on the TV → enable *Install unknown apps* for it when asked → enter the direct APK link (GitHub artifact/release, Drive direct link) → Install. HALO works, but Android asks "allow screen capture?" each start and can't auto-start after boot.

**Method 3 — USB drive:** copy the APK to a pen drive → open with a TV file manager (e.g. X-plore) → allow *Install unknown apps* → Install. Same limits as Method 2.

## 3. First run (5 minutes)
1. **Find WLED on network** (or type **Device IP**).
2. Set **Top / Right / Bottom / Left** LED counts.
3. **TEST PATTERN**: left = red, top = green, right = blue, bottom = white. Adjust **Direction** / **Start offset**.
4. **START** (accept the capture prompt once if you skipped the ADB step).
5. **Connection check**: all lines should show ✓.
6. Black video in some apps? **Capture mode ▸ COMPATIBILITY**, then STOP and START.

## 4. WLED settings (ESP32-C3)
- *Config ▸ WiFi*: **Disable WiFi sleep** ✔ (largest latency win)
- *Config ▸ Sync*: **Receive UDP realtime** ✔ (port 21324)
- *Config ▸ LED*: correct LED count. Leave WLED itself **off**; HALO lights it up.
- Give the ESP32 a fixed IP (router DHCP reservation).
- Custom firmware? Read WLED DRGB: `[2, timeout, R,G,B…]` on UDP 21324.

## 5. Limits
- **DRM video** (JioHotstar, Netflix, Prime) is blacked out by Android for every capture app. Use *DRM fallback glow* or the HDMI-capture hardware route (splitter + capture card + HyperHDR).
- TV vendors may kill background apps: allow *Auto-start / background activity* for HALO in TV settings if it stops after a while.

## 6. Tests
`tools/selftest.sh` — 20 checks: colour engine, packets, smoothing, UDP loopback, latency, jitter.
Docs: `docs/`. Fonts: Space Grotesk + JetBrains Mono (OFL).
