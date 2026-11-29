# VictoriousOS native model-admission bridge

This feature connects the existing DroidCommand-AI shared GGUF provider pool to the opt-in VictoriousOS memory governor. It does **not** create another model loader.

- The Android service binds with the ROM's signature|privileged permission and certificate checks. No root, background network server or hidden Fleet enrollment is added.
- A short, bounded Binder connection wait runs only from the model loading path; main-thread callers never block on the connection.
- If the ROM service is absent, the original on-device `RamFit` is used. If the ROM **explicitly refuses** admission, the model is not loaded.
- Reduced context is honored by the shared GGUF provider before native allocation; the original `RamFit` still protects memory.
- An eviction recommendation is **not** executed automatically; instead the admission is cancelled and the user must explicitly unload the conflicting model.
- The model's true peak RSS is not yet measured. We report `peak=0` (unknown) and the model file size as a provisional resident estimate.
- After loading, failure and unload lifecycle events are reported back to the governor. Device-specific RAM, thermal and service tests are still required.

This PR depends on the device-neutral model admission seam in #375 and the Binder/Fleet integration merged in #373. Test with `./gradlew -PincludeAndroid=true :app:testDebugUnitTest :app:ktlintCheck` and the standard APK/emulator workflows.
