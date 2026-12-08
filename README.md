# Darksiders2-Android

Unofficial Android compatibility research project for Darksiders II: Deathinitive Edition.

## 0.1.0 — Project Foundation

This is a diagnostic Android app, not a playable port. It builds an arm64-v8a C++ JNI library and probes the system Vulkan loader. It does not execute game code, render game graphics, or include proprietary files.

Target: Android 13+, ARM64. The prospective approach is an ARM64 platform compatibility layer for legally obtained game data, subject to technical feasibility and dependency licensing review. No external runtime is integrated yet.

## Build
Install JDK 17, Gradle 8.9, Android SDK 35, NDK 27.2.12479018 and CMake 3.22.1.
Run `gradle :app:assembleDebug`.
APK: `app/build/outputs/apk/debug/app-debug.apk`.
GitHub Actions also builds and uploads the debug APK.

## Device test
Install the APK on an ARM64 Android device. The home screen reports the JNI runtime ABI and Vulkan loader API version (if available). Loader version alone does not establish GPU compatibility.

No game assets, keys or proprietary executables are distributed. This repository is not affiliated with the game rights holders. Dependency licensing and runtime feasibility remain to be verified before integration.
