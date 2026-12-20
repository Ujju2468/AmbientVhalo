# HALO — Product & Architecture Plan

## 1. Problem
Old setup: < 30 fps, video/audio judder, no light in JioHotstar.
Goal: smooth, low-latency ambient light from TV power-on to power-off, light enough to never affect playback.

## 2. V1 (shipped)
- Screen capture → LED colours → WLED over UDP, 60 fps, decoupled smoothing
- LED layout: 4 sides, direction, start offset, test pattern
- Picture: brightness, saturation, smoothing, edge depth, fps, black-bar detection
- Auto-start on boot, screen-off = LEDs off, DRM fallback glow
- Monochrome D-pad UI with live LED preview

## 3. V2 backlog
- Multiple WLED devices / segments
- Corner LEDs + bottom stand gap
- Per-app profiles (e.g. lower saturation for news apps)
- Mobile companion for remote config
- Optional camera / HDMI-capture bridge for DRM content

## 4. Core state flow
`[Idle] → [Requesting capture] → [Streaming] ⇄ [Paused: screen off] → [Stopped]`

## 5. Topology
```
Screen ─► VirtualDisplay 160×90 (GPU downscale)
            │ ImageReader (halo-grab thread)
            ▼
        ColorEngine  ── zones, black bars, grading
            │ target[]
            ▼
        LedSender (halo-send thread, fixed fps, easing)
            │ UDP DRGB/DNRGB :21324  or  DDP :4048
            ▼
        ESP32-C3 + WLED ─► LED strip
```
- Pattern: two-thread pipeline, lock-free `@Volatile` snapshots, immutable `Config`.
- Storage: SharedPreferences only. No accounts, no network except local UDP.

## 6. Hard platform limits (honest)
- **DRM / secure video** (Widevine L1: JioHotstar, Netflix, Prime): Android returns black to every capture app. Not fixable in software.
- **Tunneled (sideband) playback** on some TV players bypasses the compositor → also black.
- **Android 14** needs a capture consent per session; `appops PROJECT_MEDIA allow` makes it silent.
