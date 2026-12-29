# CodeFormer Studio for Android

[![Android CI & Release](https://github.com/xlzhen-920/CodeFormerByAndroid/actions/workflows/android-release.yml/badge.svg)](https://github.com/xlzhen-920/CodeFormerByAndroid/actions/workflows/android-release.yml)

An on-device **CodeFormer** AI face restoration & enhancement Android studio built with **MNN GPU acceleration (OpenCL / Vulkan)**, **PyTorch Lite CPU fallback**, **ML Kit face detection**, **Foreground Service background protection**, **real-time hardware telemetry**, and **Material Design 3 (Jetpack Compose)**.

[中文文档 (Chinese Documentation)](#-中文文档)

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
  - Live `GPU %`, `CPU %`, `RAM %`, App PSS memory, GPU renderer name (EGL), and thermal status in a persistent top pill and expandable `ModalBottomSheet` sparkline dashboard.
- **Material Design 3 & 7 Languages**
  - Dynamic Color (Android 12+), Dark/Light themes, interactive Before/After split slider with pinch-to-zoom, and full localization in **English, 简体中文, 日本語, 한국어, Español, Français, Deutsch**.
- **In-App Model Import**
  - Supports importing both `.mnn` (GPU) and `.ptl` (CPU fallback) model files directly from device storage in **Engine Settings**.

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
   Or download the APK + `codeformer_fp16.mnn` + `codeformer.ptl` directly from **GitHub Releases** and import the models in **Engine → Import Model (.mnn / .ptl)** if using a lightweight APK.

---

## 中文文档

**CodeFormer Studio** 是基于 **CodeFormer** 人脸修复与增强模型的 Android 端侧应用，全面支持 **手机 GPU 硬件加速（OpenCL / Vulkan）**、**批量照片修复**、**前台服务后台防杀保活**、**GPU / CPU / 内存实时监控** 以及 **Material Design 3（Jetpack Compose）** 现代化界面。

### 核心特性

- **手机 GPU 加速推理（MNN OpenCL / Vulkan）**
  - 通过原生 C++ JNI（`libcodeformer_mnn.so` + `libMNN.so`）直接操作 Bitmap 像素，支持 OpenCL 与 Vulkan SSBO Buffer 精确计算，并持久化着色器缓存。
  - 自动适配不同芯片：优先尝试 `OpenCL`，在仅开放 Vulkan 的机型（如 Pixel Tensor、部分天玑机型）自动切换 `Vulkan GPU`，未导入 `.mnn` 模型时自动降级至内置 `codeformer.ptl` CPU 兜底。
- **批量修复与后台防杀服务**
  - 支持系统 Photo Picker 多选相册照片及一键加载 17 张内置老照片样例，支持 `MediaStore` 一键导出至系统相册 `Pictures/CodeFormer/`。
  - 所有模型加载与批量推理均托管于 `BatchRestorationService` 前台服务，配合常驻通知栏进度条与 `PARTIAL_WAKE_LOCK`，切到桌面或锁屏也不会被系统强杀。
  - 集成 **ML Kit 端侧人脸检测**，支持整图自动裁切人脸修复后羽化融合回原图。
- **实时硬件性能监控**
  - 顶部常驻性能胶囊实时显示 `GPU %`、`CPU %`、`RAM %`、App 占用内存及当前计算后端；点击可展开实时折线图仪表盘，查看 GPU 型号与温控状态。
- **Material Design 3 与 7 国语言**
  - 支持 Android 12+ 动态取色（Dynamic Color）、深浅色主题、交互式修复前后滑动对比（支持双指缩放），完整适配 **英语、简体中文、日语、韩语、西班牙语、法语、德语**。
- **应用内双模型导入**
  - 在「引擎与设置」页面支持直接从手机存储导入 `.mnn`（GPU 模型）与 `.ptl`（CPU 兜底模型）。

### 模型转换与编译

1. 使用转换脚本导出 `codeformer_fp16.mnn`：
   ```bash
   pip install MNN onnx
   python tools/export_codeformer_mnn.py --onnx codeformer.onnx --out app/src/main/assets/codeformer_fp16.mnn
   ```
2. 执行 `./gradlew assembleDebug` 编译 APK，或直接在 GitHub **Releases** 下载 APK 与两种模型文件并在 App 内导入使用。
