# HALO Design System

## Principles
1. **Monochrome UI, colour lives in the LEDs.** The only colour on screen is the live preview.
2. **One motion signature:** focus inverts (black→white) + 3% lift, 160 ms decelerate.
3. **10-foot legible:** ≥ 15 sp body, ≥ 54 dp targets, high contrast.
4. **Zero-cost idle:** animations only run while visible.

## Tokens (`Tok` in Ui.kt)
| Token | Value | Use |
|---|---|---|
| `BG` | #000000 | canvas |
| `INK` | #FFFFFF | primary text, focus fill |
| `SURFACE` | #0D0D0D | row background |
| `LINE` | #262626 | hairlines |
| `MUTED` | #8A8A8A | values, captions |
| `FAINT` | #3A3A3A | idle LEDs, hints |
| `MOTION` | 160 ms | all transitions |
| `display` | Space Grotesk 700 | wordmark, buttons |
| `body` | Space Grotesk 500 | row labels |
| `mono` | JetBrains Mono 500 | numbers, status |

Spacing: 8 dp grid (8 / 10 / 22 / 28 / 44 / 56). Radius: rows 14 dp, pills 28 dp.
Naming rule: role-based (`MUTED`), never value-based (`GRAY_8A`).

## Components
| Component | Props | D-pad behaviour |
|---|---|---|
| `pill(text, onClick)` | label, action | OK = action; focus = invert |
| `Row(title, value, step?, click?)` | value provider, ±step, click | ◀▶ step (×5 held), OK = click/step, BACK → home |
| `PreviewView` | — reads `Live` | not focusable |
| `label(...)` | size, face, colour, tracking | — |
| `Invert` | view, bg, texts | owns focus animation |

## Token → component matrix
| | BG | INK | SURFACE | LINE | MUTED | FAINT | MOTION | display | body | mono |
|---|---|---|---|---|---|---|---|---|---|---|
| pill | ● | ● | | | | | ● | ● | | |
| Row | ● | ● | ● | | ● | | ● | | ● | ● |
| PreviewView | | | | ● | | ● | | | | |
| Header/status | ● | ● | | | ● | ● | | ● | | ● |

## Release checklist
- [ ] `tools/selftest.sh` passes
- [ ] Every control reachable by D-pad; BACK never traps
- [ ] No colour except LED preview
- [ ] Test on real TV: YouTube 60 fps clip, no judder, LED FPS ≥ 55
- [ ] Bump `versionCode`
- Deprecation: rename tokens only with a one-release alias.
