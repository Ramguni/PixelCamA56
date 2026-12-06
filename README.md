# PixelCam A56 — Computational Camera for Samsung Galaxy A56 5G

A custom Android Kotlin + CameraX camera app designed specifically to bring **Pixel Camera-style features** to devices with **LIMITED Camera2 API (no RAW capture)**, such as the **Samsung Galaxy A56 5G (Exynos 1580)**.

## Supported Features (No Root Required)

- **HDR+ (Mertens Exposure Fusion):** 3-shot exposure bracket (`-2 / 0 / +1.5 EV`) aligned and fused in software.
- **Night Sight:** 6-frame aligned burst stacking with noise averaging and adaptive shadow lift.
- **Astrophotography:** Accelerometer steadiness detector + 12-frame star-preserving stacking.
- **Portrait Mode & Portrait Light:** Offline Google ML Kit subject segmentation + creamy lens bokeh + directional subject relighting.
- **Long Exposure & Action Pan:** 10-frame temporal motion averaging (waterfalls/light trails) or ML-masked horizontal Action Pan blur.
- **Top Shot:** 5-frame rapid burst with Laplacian sharpness scoring that saves the crispest frame.
- **Panorama:** 4-tile guided horizontal sweep with feather-blended seam stitching.
- **Pixel Color Profiles:** Pixel Natural (tames Samsung oversaturation), Pixel Vibrant, and B&W Film, plus live Dual Exposure, Shadow Lift, and Warmth sliders.
- **Framing Tools:** Gyroscope horizon leveler, top-down flat-lay target, 3x3 & Golden Ratio grids, and 3s/10s timer.
- **Pro Mode & Video:** Manual ISO/shutter controls (within Samsung Camera2 limits), 1080p 30/60fps, 4K 30fps, and Time-Lapse.
- **CameraX Vendor Extensions:** Automatically enables Samsung's native HDR / Night / Bokeh hardware extensions when exposed by One UI.

## How to Build the Installable APK (No PC Needed — GitHub Actions)

1. Create a new repository on **GitHub** (public or private) named `PixelCamA56`.
2. Extract this ZIP and upload all files (including the hidden `.github/workflows/build-apk.yml` folder) to the repository's `main` branch.
3. Open the **Actions** tab in your GitHub repo — the **Build PixelCamA56 APK** workflow starts automatically (or click **Run workflow**).
4. Wait ~3–4 minutes for the green checkmark, open the completed run, and download **`PixelCamA56-APK`** under **Artifacts**.
5. Unzip and install `app-debug.apk` on your **Samsung Galaxy A56 5G** (enable *Install unknown apps* when prompted).

## Building Locally in Android Studio

1. Open the extracted `PixelCamA56` folder in **Android Studio Ladybug (2024.2+)** with JDK 17.
2. Let Gradle sync, then run **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
