# OxygenOS 16 Design System & Motion Specification

Every surface across `host-app/` and all 5 guest apps in `rom-apps/` consumes the shared `:shared-design` module (`com.concorde.os.design`), delivering consistent visual and kinetic parity with **OnePlus OxygenOS 16**.

---

## 1. Dual Native Color Palettes (`OxygenColors.kt`)

| Token | Pure OLED Dark (Default) | Crisp Ceramic Light | Role |
| :--- | :--- | :--- | :--- |
| `canvas` | `#000000` | `#F7F7F9` | Root viewport & screen canvas |
| `elevatedCard` | `#141416` | `#FFFFFF` | Grouped Settings cards & Bento tiles |
| `secondaryContainer` | `#1F1F23` | `#EFEFF2` | Inactive pills, search bars, nested containers |
| `frostedGlass` | `rgba(28, 28, 32, 0.72)` | `rgba(255, 255, 255, 0.75)` | Fluid Cloud, Control Center, Shelf, Smart Sidebar |
| `glassSpecularBorder` | `rgba(255, 255, 255, 0.10)` | `rgba(255, 255, 255, 0.40)` | `1.dp` top-edge specular gradient border |
| `signatureRed` | `#EB0028` | `#EB0028` | Primary CTAs, `"Red 1"` digits, Root/Turbo badges |
| `oxygenBlue` | `#1A73E8` | `#1A73E8` | Active connectivity / Split Control Center toggles |
| `trinityEmerald` | `#1DB954` | `#1DB954` | Trinity Engine stability & verified SHA-256 states |
| `warningAmber` | `#F5A623` | `#F5A623` | Root approval prompts, stealth & ADB notices |
| `hairlineDivider` | `rgba(255, 255, 255, 0.12)` | `rgba(0, 0, 0, 0.08)` | `0.5.dp` internal card row dividers only |

---

## 2. Geometry, Spacing & Corner Radii (`OxygenTheme.kt`)

| Constant | Value | Applied To |
| :--- | :---: | :--- |
| `bentoRadius` | `24.dp` | `"About ConcordeOS"` 2×2 spec cards, VM Instance cards |
| `controlCenterRadius` | `24.dp` | Split Control Center panels & Concorde Shelf cards |
| `groupedCardRadius` | `20.dp` | Settings grouped card sections |
| `resizableIconRadius` | `16.dp` | Home screen `1x1`, `1x2`, and `2x2` icon tiles |
| `pillShape` | `CircleShape` (`50%`) | Fluid Cloud pill, switches, vertical sliders, `2x1` quick toggles |
| `screenGutter` | `16.dp` | Horizontal screen margins |
| `cardGap` | `12.dp` | Vertical gap between distinct cards |
| `hairline` | `0.5.dp` | Internal dividers inside `OxygenGroupedCard` only |

---

## 3. Typography & The Signature `"Red 1"` Rule (`OxygenTypography.kt`)

- **`OneSansTypography`:** Geometric Neo-Grotesque hierarchy with tabular lining numerals (`fontFeatureSettings = "tnum"`) so ticking clocks, uptimes, and Trinity FPS counters never jitter horizontally.
- **Flux Themes 2.0 Font Switching:** `FluxClockFontStyle` toggles between `ONE_SANS` (clean sans-serif) and `FLUX_SERIF` (high-contrast display serif) for Lock Screen & Shelf hero clocks.
- **`RedOneFormatter` / `RedOneText` / `OnePlusClockText`:** Splits input text into `RedOneSegment(text, isRedOne)` runs and paints every `'1'` character in `#EB0028` (`OxygenTheme.colors.signatureRed`).

---

## 4. API-Adaptive Gaussian Glass (`GaussianGlass.kt`)

- **Android 12–16 (API 31+):** `OxygenGlassSurface` applies real hardware `Modifier.blur(28.dp)` exclusively to the background backdrop slot so foreground typography remains razor-sharp, layered with `frostedGlass` fill and a `1.dp` vertical specular edge gradient.
- **Android 10–11 (API 29–30):** Gracefully falls back to translucent luminous surface shading and specular edge highlight without triggering `RenderEffect` crashes.

---

## 5. Parallel Processing 2.0 Physics (`OxygenMotion.kt`)

| Animation Spec | Stiffness | Damping Ratio | Usage |
| :--- | :---: | :---: | :--- |
| `SnappyLaunchSpring` | `520f` | `0.86f` | Launching windows, tapping tiles, card press rebound |
| `SilkySettleSpring` | `320f` | `0.92f` | Collapsing sheets, rubber-band overscroll snap-back |
| `FluidCloudExpandSpring` | `440f` | `0.82f` | Fluid Cloud pill width/height morph |

- **`InterruptibleTransitionController`:** Wraps Compose `Animatable<Float, AnimationVector1D>` so mid-flight swipe/back interruptions preserve live velocity vectors via `redirectTo(target, initialVelocity = currentVelocity)`.
- **`Modifier.oxygenRubberBandOverscroll(maxStretchPx = 140f)`:** Non-linear logarithmic stretch resistance via `NestedScrollConnection` + `graphicsLayer`.
- **`RefractiveRingUnlock`:** Concentric `#EB0028` + specular white expanding shockwave ring triggered for encrypted snapshot unlocks and `concorde-sud` root approvals.

---

## 6. Procedural 60fps Boot Animation (`rom-builder/scripts/make_bootanim.py`)

Generates `/system/media/bootanimation.zip` at `1080×1920 @ 60fps` packed strictly with `zipfile.ZIP_STORED` (uncompressed, required by Android's `bootanimation` daemon):

- **`part0` (plays once):** Pure OLED `#000000` canvas with orbiting `#EB0028` & `#FFFFFF` kinetic rings converging into the minimalist Concorde supersonic delta emblem.
- **`part1` (loops continuously):** Luminous breathing pulse surrounding the delta emblem + `"CONCORDE OS"` / `"BREAK MACH"` geometric wordmark.
