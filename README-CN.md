# CodeFormer Studio for Android

[![Android Build & Release](https://github.com/xlzhen-940218/CodeFormerByAndroid/actions/workflows/android-release.yml/badge.svg)](https://github.com/xlzhen-940218/CodeFormerByAndroid/actions/workflows/android-release.yml)

[English (README.md)](README.md) | **简体中文**

**CodeFormer Studio** 是基于 **CodeFormer** 人脸修复与增强模型的 Android 端侧应用，全面支持 **手机 GPU 硬件加速（OpenCL / Vulkan）**、**批量照片修复**、**前台服务后台防杀保活**、**GPU / CPU / 内存实时监控** 以及 **Material Design 3（Jetpack Compose）** 现代化界面。

---

## 核心特性

- **手机 GPU 加速推理（MNN OpenCL / Vulkan + FP16）**
  - 通过原生 C++ JNI（`libcodeformer_mnn.so` + `libMNN.so`）直接操作 Bitmap 像素，支持 OpenCL 与 Vulkan SSBO Buffer 精确计算，并持久化着色器缓存。
  - 自动适配不同芯片：优先尝试 `OpenCL`，在仅开放 Vulkan 的机型（如 Pixel Tensor、部分天玑与骁龙机型）自动切换 `Vulkan GPU`，未导入 `.mnn` 模型时自动降级至 `codeformer.ptl` CPU 兜底。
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

---

## 实机截图

| 修复前后对比 (Pixel 6 · Vulkan) | 批量工作台与后台服务 (MTK 天玑) | 引擎设置与硬件监控 (高通 Adreno) |
| :---: | :---: | :---: |
| ![修复前后对比](docs/screenshots/pixel6_compare.png) | ![MTK 批量工作台](docs/screenshots/mtk_workbench.png) | ![高通引擎设置](docs/screenshots/qcom_engine_settings.png) |

---

## 模型转换与编译

1. 使用转换脚本导出 `codeformer_fp16.mnn`：
   ```bash
   pip install MNN onnx
   python tools/export_codeformer_mnn.py --onnx codeformer.onnx --out app/src/main/assets/codeformer_fp16.mnn
   ```
2. 执行 `./gradlew assembleDebug` 编译 APK，或直接在 [GitHub Releases](https://github.com/xlzhen-940218/CodeFormerByAndroid/releases) 下载 APK 与两种模型文件并在 App「引擎与设置 → 从手机存储导入模型 (.mnn / .ptl)」中导入使用。
