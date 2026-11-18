# Cutout Breeze — reference: the Pixel fingerprint-unlock ripple

**Date:** 2026-11-18
**What this is:** the real Android SystemUI fingerprint-unlock effect ("the multi-layer animation
that goes from my finger to the whole screen"), reverse-engineered as a design reference for our
cutout gesture. Every fact below is labelled **EXTRACTED** (with the file it came from) or
**INFERRED**. Nothing here is implemented — the adaptation at the end is a proposal only.

**Which animation we got:** the **unlock** effect (the full-screen ripple), not the enrollment
animation. The enrollment fallback was not needed.

---

## 1. Method and provenance

| Item | Value |
| --- | --- |
| Device | Pixel 9, serial `51031VDAQ0008S`, Android 17 (SDK 37), build `16271449` — read-only access only (`pm path`, `pm list packages`, `getprop`, one APK pull) |
| Artifact | `/system_ext/priv-app/SystemUIGoogle/SystemUIGoogle.apk`, pulled to host temp |
| Identity | `com.android.systemui`, versionName **17**, versionCode **37** (`aapt2 dump badging`) |
| SHA-256 | `D4835A3E971E17C8D2C67CB0B1FEE7AA4A571CFDEA8BCABC44B115842A88EBE1` |
| Decode | `apktool d -s` (Apktool 2.12.1) for resources; DEX string-table parsed in Python for the embedded AGSL shader sources; class presence verified by scanning all three dex files |
| Cross-check | AOSP `platform/frameworks/base`, `main` branch (SystemUI now lives at `packages/SystemUI/` in that repo): `biometrics/AuthRippleView.kt`, `biometrics/AuthRippleController.kt`, `animation/src/.../surfaceeffects/ripple/RippleShader.kt` |

Where the effect lives (all EXTRACTED):

- `res/layout/super_notification_shade.xml` →
  `<com.android.systemui.biometrics.AuthRippleView android:id="@id/auth_ripple" android:layout_width="fill_parent" android:layout_height="fill_parent">` — a **full-screen view inside the lock-screen shade window**.
- `AuthRippleController` (same package) drives it; `RIPPLE_ANIMATION_DURATION = 800` in its companion object.
- The unlock ripple is **not** a drawable/AVD/Lottie. It is a programmatic `View.onDraw` → `canvas.drawCircle` with an **AGSL `RuntimeShader`** (`RippleShader`, shape `CIRCLE`). The complete shader source was recovered verbatim from the device's `classes2.dex` string pool.
- The device's own dex contains `RippleShader`, `DwellRippleShader`, `sparkleStrength`, `rippleSize`, `surfaceeffects` strings — the Pixel ships the same implementation as AOSP main.

Related resources found but **not** the unlock ripple (so no one chases them later):
`raw/udfps_lockscreen_fp.json` and `raw/udfps_aod_fp.json` are Lottie **icon** animations for the
sensor affordance (`fingerprint_build_on`, 46×65, 60 fps, 46 frames ≈ 767 ms, used by
`udfps_keyguard_preview.xml`); the `biometricprompt_sfps_*` Lottie files belong to the biometric
*prompt* dialog (side/power-button sensors), not the lock-screen UDFPS.

---

## 2. Spec table

Legend for "Radius over time": `p` = linear progress 0→1 over the 800 ms entrance; the radius uses
`q = STANDARD(p)` where `STANDARD = PathInterpolator(0.2f, 0f, 0f, 1f)`; all alpha fades are linear
in `p`. `R_max = 0.9 × D` where `D = max(sensor→four screen corners)` (EXTRACTED:
`AuthRippleView.radius` setter — `field = value * .9f`, `value = maxOf(x, y, width−x, height−y)`).

| # | Layer | Shape | Origin | Radius over time | Colour (hex) | Duration | Interpolator | Evidence |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | **Dwell pulse** (finger-down feedback, *before* unlock) | Two blended concentric discs (inner + outer colour) masked to one circle, plus sparkle grain; a slow liquid wobble via `distort()` | UDFPS sensor centre (`dwellOrigin`) | `r → 0.8·R_d` in 100 ms, then `0.8·R_d → R_d` over 1 900 ms; `R_d = 1.5 × sensor radius` | `wallpaperTextColorAccent` at α **255/255**; `Color.WHITE` (`#FFFFFF`) when dozing | 100 ms pulse + 1 900 ms creep (2 000 ms total, unbounded while finger is down) | pulse `LINEAR`; creep `LINEAR_OUT_SLOW_IN` | **EXTRACTED** — `AuthRippleView.startDwellRipple` + `DwellRippleShader` (AGSL from device dex; Kotlin file not located in AOSP) |
| 2 | **Center fill** (the wash that covers the screen) | Filled disc, SDF edge softened by blur | sensor centre | `r = 1.25 × ring r`; at p=0.20 → 0.63·R_max, p=0.56 → 1.14·R_max; **α**: fade-in p 0→0.15, fade-out 0.15→0.56 (**dead at 448 ms**) | `wallpaperTextColorAccent` at α **62/255 (≈24 %)**; default `#FFFFFF` | 800 ms (shared) | fades linear in `p`; radius on `STANDARD` | **EXTRACTED** — `RippleShader` SHADER_CIRCLE_MAIN (`sdCircle(p−c, radius * 1.25)`) + `AuthRippleView.updateRippleFadeParams` |
| 3 | **Base ring** (the travelling wave) | Annular band `[r, r + 0.25·r]` (thickness = 25 % of radius), SDF-softened; blur eases 1.25 → 0.5 as it grows | sensor centre | `r = R_max · q(p)`; **q(0.20) = 0.50**, **q(0.56) ≈ 0.91**, q(1.0) = 1.0 → half the screen at 160 ms, 91 % at 448 ms; **α**: fade-in p 0→0.2 (**peak exactly at 160 ms**), linear decay 0.2→1.0 (**0 at 800 ms**) | `wallpaperTextColorAccent` at α 62/255 | 800 ms (shared) | fades linear in `p`; radius on `STANDARD` (0.2, 0, 0, 1) | **EXTRACTED** — `RippleShader.circleRing` (`thicknessHalf = radius * 0.25`) + `AuthRippleView` fade params |
| 4 | **Sparkle band** (the grain you actually see) | White noise sparkles masked to the ring band, quantized to a `0.8 × pixelDensity` px grid, animated by time (`t × 0.00175`) | rides layer 3 | same band as layer 3; **α**: fade-in p 0→0.1 (**peak at 100 ms**), decay 0.4→1.0 (from 320 ms) | white sparkle `vec4(sparkle)` mixed at strength **0.3** | 800 ms (shared) | fades linear in `p` | **EXTRACTED** — `RippleShader` companion defaults (`DEFAULT_SPARKLE_RING_*`), `AuthRippleView.RIPPLE_SPARKLE_STRENGTH = 0.3f` |
| 5 | **Light-reveal scrim** (dozing / wake-and-unlock only) | `CircleReveal` on `LightRevealScrim` — the screen *brightens* in a circle from the sensor | sensor centre | reveal 0.1 → 1.0 of the same corner-distance circle | screen brightness (not a colour overlay) | 800 ms, `startDelay = keyguardFadingAwayDelay` | `LINEAR_OUT_SLOW_IN` | **EXTRACTED** — `AuthRippleController.showUnlockedRipple` / `onKeyguardFadingAwayChanged` |
| 6 | **Origin indicator** (UDFPS icon) | Lottie `fingerprint_build_on` in `udfps_keyguard_preview.xml` (46×65, 60 fps, 46 frames ≈ 767 ms, tinted `materialColorOnSurface`, 50 % of keyguard width) | sensor centre | static while finger is down; dwell ripple (layer 1) takes over as live feedback | `materialColorOnSurface` | ≈ 767 ms build-on | Lottie-authored | **EXTRACTED** — `raw/udfps_lockscreen_fp.json`, `layout/udfps_keyguard_preview.xml` |
| 7 | Sensor position on Pixel 9 (⇒ absolute radii in px) | — | ≈ centre-low on the display | — | — | — | — | **INFERRED** — comes from the fingerprint HAL at runtime; not statically extractable. All radii above are formulas; the storyboard illustrates with origin at ~74 % of screen height |

The dwell ripple's failure/success exits are also part of the language (EXTRACTED,
`AuthRippleView`):

- **failure** (`onBiometricAuthFailed`): radius retracts to 0 over **400 ms** with
  `PathInterpolator(.05f, .93f, .1f, 1f)` while α fades LINEAR 255→0 (two animators, played together);
- **success** (`onBiometricAuthenticated`): the dwell fades in **83 ms** (LINEAR), then the unlock
  ripple (layers 2–4) starts from the same point;
- bouncer appearing: dwell fades (83 ms) as well.

---

## 3. Headline numbers

- **Layer count:** 3 concurrent shader layers in the unlock ripple (center fill, base ring, sparkle
  band) + the optional light-reveal scrim (dozing path) = 4 visible layers; preceded by the dwell
  pulse (2 discs + grain) while the finger is down.
- **Total duration:** **800 ms** for the unlock ripple (`RIPPLE_ANIMATION_DURATION`); the dwell
  prelude runs up to 2 000 ms while the finger waits.
- **The stagger (linear progress p of 800 ms):**

| Event | p | time |
| --- | --- | --- |
| sparkle band peaks | 0.10 | **100 ms** |
| dwell pulse ends (separate timeline) | 0.80 of dwell | 100 ms |
| center fill peaks | 0.15 | **120 ms** |
| base ring peaks (α = 1.0, r = 0.50·R_max) | 0.20 | **160 ms** |
| sparkle decay starts | 0.40 | 320 ms |
| center fill dead | 0.56 | **448 ms** |
| everything α = 0, ring at full radius, view GONE | 1.00 | **800 ms** |

- **What the screen behind does:** the keyguard fades away as usual, and — on the
  dozing/wake-and-unlock path — the screen **brightens** in a circle expanding from the same sensor
  point (CircleReveal light-reveal scrim, same 800 ms). It never dims.
- **Origin indicator:** the Lottie fingerprint icon marks the sensor; from finger-down the dwell
  ripple is the live feedback (full α — much more present than the unlock ripple); on success it
  fades in 83 ms and the unlock ripple radiates from the same point.
- **How the effect exits:** there is **no reverse/exit tween**. The ring's α decays linearly from
  p=0.2 to p=1 while its radius keeps growing, so the wave *dissolves as it expands* and is fully
  transparent exactly at full size; the view then sets `visibility = GONE`. Growth and exit are one
  animation.
- **What it costs:** one full-screen `drawCircle` per frame with one AGSL shader (masked to twice
  the ring radius to cut overdraw), plus the scrim. No bitmaps, no Lottie on the hot path.

### Verbatim constants (EXTRACTED)

```
RIPPLE_ANIMATION_DURATION   800 ms                        AuthRippleController companion
RIPPLE_SPARKLE_STRENGTH     0.3f                          AuthRippleView / RippleShader
ripple colour α             62 (of 255)                   AuthRippleView.setLockScreenColor
colour source               R.attr.wallpaperTextColorAccent  AuthRippleController.updateRippleColor
radius scale                0.9 × max(sensor→corners)     AuthRippleView.radius setter
ring band                   [r, r + 0.25·r]               RippleShader circleRing (thicknessHalf = radius * 0.25)
center fill radius          1.25 × r                      SHADER_CIRCLE_MAIN (sdCircle(…, radius * 1.25))
baseRing fades              in 0→0.2 · out 0.2→1.0        AuthRippleView.updateRippleFadeParams
centerFill fades            in 0→0.15 · out 0.15→0.56     AuthRippleView.updateRippleFadeParams
sparkleRing fades           in 0→0.1 · out 0.4→1.0        RippleShader companion defaults
geometry curve              PathInterpolator(0.2, 0, 0, 1) "STANDARD"  RippleShader
blur                        lerp(1.25 → 0.5, curved p)    RippleShader
sparkle grain               0.8 × pixelDensity grid · t × 0.00175       SHADER_CIRCLE_MAIN
dwellPulseDuration          100 ms LINEAR                 AuthRippleView
dwellExpandDuration         2000 − 100 ms LINEAR_OUT_SLOW_IN            AuthRippleView
dwellRadius                 sensorRadius × 1.5            AuthRippleView
dwell distortion            0.4 (radial 75·p·s / xy 75·s) AuthRippleView init
fadeDuration (dwell)        83 ms LINEAR                  AuthRippleView
retractDuration             400 ms · PathInterpolator(.05,.93,.1,1)     AuthRippleView
light reveal                CircleReveal · 800 ms · LINEAR_OUT_SLOW_IN (+keyguardFadingAwayDelay)
```

One nuance, stated honestly: `startUnlockedRipple`'s `ValueAnimator` sets no interpolator, so the
animator fraction itself rides the platform default (AccelerateDecelerate — **INFERRED**, platform
behaviour) before `RippleShader` applies `STANDARD` for geometry and the linear fades for α. The
shader contract says raw progress is "expected to be linear" (EXTRACTED comment); the storyboard
follows the contract (linear `p` for fades and peaks, `STANDARD` for radius).

### What was not recovered

- `DwellRippleShader.kt` Kotlin (the inner/outer colour mapping at each dwell progress). Its AGSL
  source **was** recovered from the device dex (uniforms `in_innerColor`, `in_outerColor`,
  `in_innerRadius`, `in_outerRadius`, sparkle); the exact Kotlin keyframes were not.
- The runtime sensor coordinates and the runtime `wallpaperTextColorAccent` value (HAL/theme
  resolved at runtime).
- The keyguard fade-away duration (separate subsystem, not part of this effect).

---

## 4. Adaptation proposal for the cutout gesture — PROPOSED, not implemented

Mapping to our lens language (`docs/design/motion.md`) and our 120–200 ms feedback budget. The
one-sentence version: **keep the pixel's structure (origin → transient veil → travelling ring →
grain), re-scale it to the photo rect, and speak it in springs and bronze.**

1. **Touch-down (0 ms) — the dwell pulse.** At the finger, a small bronze pulse at **full α**
  (the dwell lesson: the touch acknowledgment may be more present than the reveal), radius →
  0.8 × (1.5 × touch-target) over ~100 ms, then a slow creep while the matte runs. This *is* the
  120–200 ms feedback budget: the pulse lands inside 100 ms and never blocks the gesture
  ("gestures never wait for inference").
2. **Matte computing — the veil.** The photo is taken over by the center-fill layer: a disc at
  1.25 × the ring radius, bronze-veiled at ≈24 % α (our `bronze` standing in, as in the
  storyboard), fading in by 15 % of the entrance. The veil is a **transient** — dead by 56 % — so
  the matte result replaces it rather than fighting it. Out-of-focus, not grey: the veil reads as
  "developing", matching "a photo that is still loading looks out of focus".
3. **Completion — one orchestrated entrance.** When the matte result is ready, three layers from
  the touch point across the **photo rect** (not the screen): `R_max = 0.9 × max(touch→photo
  corners)`, ring thickness 25 % of r, fill at 1.25 × r, `STANDARD`-shaped curve (fast carry, calm
  settle — the same feel as our critically damped springs). Re-scale Pixel's 800 ms to our
  `glide`/`drift` lane: **≈ 360 ms total**, keeping the *proportions* (fill peak 15 %, ring peak
  20 %, sparkle decay from 40 %). One entrance only — never a second pulse for the result.
4. **Grain = our AI sparkle.** Our tokens already say AI is signalled by a bronze sparkle glyph;
  the Pixel's 0.3-strength white grain is the same idea done in shader. Adopt a ~2 px quantized
  bronze/ink grain inside the ring band, decaying from 40 %, instead of a static sparkle icon.
5. **Failure — retract, don't shake.** If the matte fails: radius → 0 over ~400 ms on
  `PathInterpolator(.05,.93,.1,1)` (which is almost exactly our ζ = 1 settle feel) with a linear α
  fade — the dwell failure behaviour, verbatim.
6. **Exit — dissolve while growing.** No reverse tween, no pop: the ring's α decays linearly from
  20 % of the entrance to the end while the radius still grows. The wave is over exactly when the
  result is fully in place.
7. **Reduced motion:** radius expansion collapses to the veil + result crossfade only (grain off),
  per motion.md's reduced-motion rules.
8. **Implementation notes if adopted:** one draw pass, pre-computed ring geometry, no per-frame
  allocations; AGSL `RuntimeShader` needs API 33 — below that, a radial-gradient ring plus a
  pre-baked grain texture tiles the same look. Photo-rect maths (`TileMath`-style contain fit)
  already exists in the viewer pipeline.

Tuning target on the Pixel 9: the pulse's first visible frame ≤ 100 ms from touch-down; entrance
started only by matte completion; no frame where both veil and result are at > 50 % α (the fill
must die before the result is fully revealed).
