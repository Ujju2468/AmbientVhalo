# Code Review + Debug Report

## Debug report: why the old app lagged
| Symptom | Root cause | HALO fix |
|---|---|---|
| < 30 fps, video + audio stutter | Full-res frames copied to CPU every frame → GPU/CPU contention with the video pipeline | Capture at 160×90; GPU downscales during composition (~57 KB/frame, ~0.2 ms work) |
| Laggy LEDs | HTTP/JSON (TCP) per frame to the ESP32 | Fire-and-forget UDP realtime (DRGB/DNRGB/DDP) |
| Stepping colours | Output tied to capture rate (static screen = no frames) | Separate fixed-rate sender with time-based easing |
| No light in JioHotstar | Widevine secure video → Android returns black | Platform limit; DRM fallback glow + hardware route (README) |

## Code review
**Summary:** Small, dependency-free, two-thread pipeline. Compiles clean against API 34; engine covered by 17 JVM tests.

### Fixed during review
| # | File | Issue | Severity |
|---|---|---|---|
| 1 | Platform.kt | Exported `BootReceiver` accepted any explicit intent → now only real boot actions | 🟠 Security |
| 2 | LedSender.kt | Hostname that failed once (Wi-Fi not up at boot) never retried → retries every 5 s | 🟠 Correctness |
| 3 | AmbientService.kt | Shutdown could race an in-flight frame → all teardown runs on the grab thread | 🟠 Concurrency |
| 4 | AmbientService.kt | Android 14 crash if no projection callback before `createVirtualDisplay` → registered first | 🔴 Crash |
| 5 | Platform.kt | Android 14 "share one app" mode would break on app switch → forces whole display | 🟠 Correctness |

### Known / accepted
| # | Item | Note |
|---|---|---|
| 1 | Test sender `stop()` joins on UI thread | ≤ 1 frame in practice (thread is unparked) |
| 2 | Black-bar detection can grow in long dark scenes | Needs 0.5 s agreement + symmetric bars; shrinks instantly |
| 3 | Not verified on your Sansui unit | Needs a real-device run; see README checklist |

**Verdict:** Approve for sideload testing.

## Addendum: v1.1 (codec mode, diagnostics, finder)
| # | File | Finding | Status |
|---|---|---|---|
| 6 | CodecBridge.kt | Encoder may re-announce its format → a 2nd decoder would leak | Fixed (guard) |
| 7 | CodecBridge.kt | Decoder feed blocks grab thread ≤ 10 ms | Accepted |
| 8 | Manifest | WLED `/json/info` is plain HTTP → `usesCleartextTraffic` enabled; only the user-entered host is contacted | Accepted |
| 9 | Diagnostics.kt / Finder | Finder could call back twice (failure + timeout) | Fixed |
| 10 | Not runtime-verified here | Codec mode, NSD finder, `/json/info` check need a real TV + ESP32 | Open: use *Connection check* |

Measured on loopback (software chain only, excludes Wi-Fi and TV capture): median frame → UDP **11 ms**, worst packet gap **17 ms** at 60 fps.
