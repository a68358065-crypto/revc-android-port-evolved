# VICE MOBILE — Source Audit 01 (Android + Renderer)

Date: 2026-11-28
Audited branch: `miami`
Working branch: `vice-mobile-dev`

## Verified architecture

- Android launcher uses SDLActivity (`GameActivity extends SDLActivity`).
- Native shared library loading is configured as SDL2, OpenAL, mpg123, and `reVC`.
- Android CMake points from `android/launcher/app` to the repository root and includes the game CMake project.
- `cmake/android/AndroidConfig.cmake` configures vendor SDL2/OpenAL/mpg123 include and library paths by `ANDROID_ABI`, and fails fast if vendor libraries are absent.
- Android touch controls are a Java overlay (`TouchControlsView`) that feeds native input via JNI in `src/skel/android/TouchControls.cpp`; the touch state is consumed by SDL/game input.
- The game uses librw; the repository CMake adds `vendor/librw` and then `src`.
- The Android Gradle configuration targets SDK 35, min SDK 24, NDK 27.2.12479018, and includes arm64-v8a and armeabi-v7a.

## Important performance/render findings

1. **Render-scale UI is disabled.** `TouchControlsView.java` has `RENDER_SCALE_UI_ENABLED = false`. Its render scale panel and calls are currently unreachable from normal touch UI.
2. **JNI render-scale symbols need verification.** Java declares `nativeSetRenderScale(int)` and `nativeGetRenderScale()`; the audited `src/skel/android/TouchControls.cpp` currently contains touch input, menu mouse, skip-cutscene, game-context methods, but no render-scale JNI implementations. Do not enable the UI until the bridge and engine-side implementation are confirmed.
3. **No FPS cap UI/control was verified in this audit.** A safe frame cap needs a timing-loop integration and must be tested against game physics, which is known to be sensitive to high FPS in upstream reVC.
4. **Do not assume Vulkan.** Current target path is SDL2 + librw/OpenGL ES. Mali-G57 support must be benchmarked; changing backend blindly is not a performance fix.
5. **Do not tune pool sizes or texture budgets before measuring.** The Android config already has platform-specific vehicle pool sizing. Memory changes can create gameplay regressions.

## Initial target profile (hypotheses only, not benchmarks)

- API: existing OpenGL ES route
- Render scale: native 100% until a verified offscreen scaling implementation exists
- FPS: start at 30 FPS for stability tests; compare 30/45/60 only when a reliable cap is implemented
- Visual options: only use engine-supported toggles; test shadows, effects, draw distance independently
- Validation: cold start, menu, new game, foot movement/camera, vehicles, effects, audio, save/load, 10-minute thermal session

## Immediate implementation plan

1. Get the branch's CI workflow running and capture a real debug APK build result.
2. Trace librw Android/OpenGL ES device and viewport creation; identify supported render-scale hooks.
3. Implement a guarded native render-scale API only if engine support is found; otherwise remove/keep disabled the stale UI declarations to avoid accidental JNI failures.
4. Build VICE MOBILE's asset-folder/PC-version detection/import UX separately from the game engine, using Android SAF (Storage Access Framework) where possible instead of broad storage permission.
5. Add diagnostics (GPU/renderer string, resolution, frame-time averages, build commit) without claiming performance gains.
6. Test on the actual Mali-G57 device.

## Evidence / source paths

- `android/launcher/app/src/main/java/com/revc/game/GameActivity.java`
- `android/launcher/app/src/main/java/com/revc/game/TouchControlsView.java`
- `src/skel/android/TouchControls.cpp`
- `src/skel/android/TouchControls.h`
- `android/launcher/app/CMakeLists.txt`
- `android/launcher/app/build.gradle`
- `cmake/android/AndroidConfig.cmake`
- `src/core/config.h`
- `src/renderer/Renderer.cpp`, `src/renderer/Renderer.h`
- root `CMakeLists.txt`

This is a source-level audit, not a successful compile or on-device test.
