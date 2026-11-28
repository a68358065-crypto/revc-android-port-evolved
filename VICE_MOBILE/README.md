# VICE MOBILE — Development Branch

This branch is the working area for the VICE MOBILE Android adaptation based on this repository's reVC Android engine.

## Ground rules
- The PC executable is used only as a version/reference detector; it is not executed on Android.
- Users provide their own legally obtained GTA Vice City files. Game assets and executables are not redistributed.
- Target device for initial profiling: Xiaomi Note 14S, Mali-G57 MC2, Android/HyperOS 3, non-root.
- Start with the existing SDL2 + OpenGL ES path. No forced Vulkan or unsupported GPU driver replacement.
- Optimization changes must be measured and reversible.

## Milestones
1. **Baseline build** — build the untouched Android engine on CI and save an APK artifact.
2. **Source audit** — map Android entry/activity, JNI/native startup, asset path, renderer and touch input.
3. **VICE MOBILE identity/import layer** — launcher UI, PC data folder scan, EXE metadata validation, safe asset-folder selection.
4. **Performance controls** — add configurable frame cap/render scale and renderer diagnostics only where engine hooks support them.
5. **Mali validation** — test startup, menus, gameplay, heat, frame pacing and crashes on target device.
6. **Release candidate** — reproducible CI build and user test checklist.

## Build
GitHub Actions workflow: `.github/workflows/vice-mobile-ci.yml` (branch `vice-mobile-dev`).
Debug APK is uploaded as an Actions artifact after a successful build.

## Status
- [x] Dedicated development branch created
- [x] CI build workflow added
- [ ] First CI build verified
- [ ] Baseline APK obtained
- [x] Renderer/source audit completed
- [ ] VICE MOBILE launcher/import UI integrated
- [ ] Mali-G57 performance tested


## Latest audit

See [`AUDIT_01_ANDROID_RENDERER.md`](./AUDIT_01_ANDROID_RENDERER.md). Key caution: the existing render-scale UI is disabled and its Java native method declarations were not matched to implementations in the audited JNI bridge. Do not enable that control before tracing/implementing the native engine path.
