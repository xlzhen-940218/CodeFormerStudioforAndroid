# CodeFormer Studio for Android

[![Android Build & Release](https://github.com/xlzhen-940218/CodeFormerByAndroid/actions/workflows/android-release.yml/badge.svg)](https://github.com/xlzhen-940218/CodeFormerByAndroid/actions/workflows/android-release.yml)

**English** | [简体中文 (README-CN.md)](README-CN.md)

An on-device **CodeFormer** AI face restoration & enhancement Android studio built with **MNN GPU acceleration (OpenCL / Vulkan)**, **PyTorch Lite CPU fallback**, **ML Kit face detection**, **Foreground Service background protection**, **real-time hardware telemetry**, and **Material Design 3 (Jetpack Compose)**.

---

## Key Features

- **On-Device GPU Acceleration (MNN + OpenCL / Vulkan)**
  - Native C++ JNI bridge (`libcodeformer_mnn.so` + `libMNN.so`) with OpenCL & Vulkan SSBO Buffer compute backends, shader caching, and FP16 weight compression (`codeformer_fp16.mnn`, ~189 MB).
  - Automatic fallback chain: `OpenCL` → `Vulkan GPU` → `PyTorch Lite CPU (codeformer.ptl)`.
- **Batch Restoration & Background Protection**
  - Multi-photo import via Android Photo Picker + 17 built-in sample portraits.
  - Runs inside `BatchRestorationService` (`foregroundServiceType="dataSync"`) with a persistent progress notification and `PARTIAL_WAKE_LOCK`, preventing the OS from killing inference when the app is backgrounded.
  - Optional **ML Kit** face detection automatically crops faces in full photos, restores them at `512×512`, and feathers them seamlessly back into the original image.
- **Real-Time Hardware Telemetry**
  - Live `GPU %`, `CPU %`, `RAM %`, App PSS memory, GPU renderer info (EGL), and thermal status in a persistent top pill and expandable `ModalBottomSheet` sparkline dashboard.
- **Material Design 3 & 7 Languages**
  - Dynamic Color (Android 12+), Dark/Light themes, interactive Before/After split slider with pinch-to-zoom, and full localization in **English, 简体中文, 日本語, 한국어, Español, Français, Deutsch**.
- **In-App Dual Model Import**
  - Supports importing both `.mnn` (GPU) and `.ptl` (CPU fallback) model files directly from device storage in **Engine → Import Model (.mnn / .ptl)**.

---

## Screenshots

| Before / After Comparison (Pixel 6 · Vulkan) | Batch Workbench (MTK Dimensity · Background Service) | Engine & Telemetry Settings (Qualcomm Adreno) |
| :---: | :---: | :---: |
| ![Before After Comparison](docs/screenshots/pixel6_compare.png) | ![MTK Batch Workbench](docs/screenshots/mtk_workbench.png) | ![Qualcomm Engine Settings](docs/screenshots/qcom_engine_settings.png) |

---

## Model Export & Build

1. **Convert ONNX / PyTorch weights to FP16 MNN**:
   ```bash
   pip install MNN onnx
   python tools/export_codeformer_mnn.py --onnx codeformer.onnx --out app/src/main/assets/codeformer_fp16.mnn
   ```
2. **Build Debug / Release APK**:
   ```bash
   ./gradlew assembleDebug
   ```
   Or download the APK + `codeformer_fp16.mnn` + `codeformer.ptl` directly from [GitHub Releases](https://github.com/xlzhen-940218/CodeFormerByAndroid/releases) and import the models in **Engine → Import Model (.mnn / .ptl)**.
