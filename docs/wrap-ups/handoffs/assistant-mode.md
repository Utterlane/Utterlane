# Floating microphone Assistant spike

This is a local debug prototype. It starts at the explicitly designated default-tracking commit `16910cbf31dd69000f83b87bf24e4f1058ce1c24` (version 2.7.0, code 242). The live default branch was one commit ahead at `22918bfaf30c96e6955a3af08e8808f166f50e17`. The public delta updates links, documentation, About/Settings links and matching tests, and version metadata to 2.7.1/243; it does not change the floating microphone, capture, queue, native pins, or debug application-ID mechanism. The spike does not pull or incorporate that delta.

## Model-enabled local build

- Use `qa-artifacts/assistant-poc/b9bd9cc98c51dd11da4e21d27e213ea299718d92a9ea28742881e87980308599/Utterlane-assistant-poc.apk` within the prototype worktree. APK Signature Scheme v2 verified; 116,600,906 bytes, SHA-256 `b9bd9cc98c51dd11da4e21d27e213ea299718d92a9ea28742881e87980308599`. The package is `io.github.lrq3000.utterlane.assistantpoc` version `2.7.0` (`242`), `arm64-v8a`.
- The package contains the pinned Needle 3 weights and Cactus JNI bridge. The app starts the model in a non-exported isolated process. The package has no direct-call permission. The offline test receipt `qa-artifacts/assistant-poc/model-enabled-receipt.md` records package and Android runtime evidence separately.
- The exact APK installed and cold-launched on the disconnected API 34 Google APIs AVD, with Android reporting `arm64-v8a` as the app ABI. This establishes package launch on that ARM64-translating guest. An intermittent host ADB connection interrupted the model and UI instrumentation, so isolated service inference, on-device command privacy, and the populated system dialer have no observed result.

## Prior model-free build

- Use `qa-artifacts/assistant-poc/68ef49940ae4d027e3e8547cc9316332a4c7692d1c6bd11d25ca2148125a1d1b/Utterlane-assistant-poc.apk` within the prototype worktree. APK Signature Scheme v2 verified; 80,213,370 bytes, SHA-256 `68ef49940ae4d027e3e8547cc9316332a4c7692d1c6bd11d25ca2148125a1d1b`. The package remains `io.github.lrq3000.utterlane.assistantpoc` version `2.7.0` (`242`), `arm64-v8a`.
- The incremental offline batch built the APK and compiled or reused the instrumentation output. All **78 focused JVM checks** passed, zero skipped. Before the fix, the three new tests reproduced the dismissal, Settings copy, and animated hit-test failures on `ff6403f`. The suspended-command test exercises the real floating service and overlay using a controlled pending reply and checkpoint; it does not exercise JNI, Android audio storage, or a real dialer.
- APK inspection confirms the distinct launcher/app and accessibility labels, non-exported isolated model service, no direct-call permission, and absence of the optional model and bridge. Neither real JNI loading/timeout behavior nor an actual Android overlay start was observed. The earlier APK and failure report remain available.

## Initial local build

- Package `io.github.lrq3000.utterlane.assistantpoc`, version `2.7.0` (`242`), minimum API 26, target API 36, `arm64-v8a`. Android build-tools 36 verified APK Signature Scheme v2 and the isolated worker declaration; there is no phone-call permission. The APK is 78,883,352 bytes, SHA-256 `7afe783282fac29b494c25d10c86d19fe03a8c5ba30cff2d260bbd6ff38eb2e2`.
- The retained file is `qa-artifacts/assistant-poc/7afe783282fac29b494c25d10c86d19fe03a8c5ba30cff2d260bbd6ff38eb2e2/Utterlane-assistant-poc.apk` relative to the prototype worktree. The signed package contains neither optional weights nor the optional native bridge.
- The offline Gradle batch built the APK and compiled Android instrumentation. JVM XML reports: floating mic 59, placement 4, queue transfer 5, and proposal/fallback 4; all 72 passed, zero skipped. These are JVM or Android simulation checks. They do not prove on-device rendering, actual capture, editor/clipboard behavior, inference, or dialer launch.
- The exact three optional native inputs were not found in the inspected project and standard model caches. The optional native link, library load, real inference and end-to-end dialer path remain unverified. No guest was claimed: the potentially compatible Android 9 pool record disagreed with its consumer/status records, and no existing compatible AVD was both available and released.

## Review follow-up

- Dismissing an Assistant take releases the overlay immediately if a command is pending. The cancelled operation still checkpoints recoverable audio, clears command scratch, and cannot dispatch a late action.
- The shared Settings prompt now describes cancelling the Assistant command and keeping recoverable audio after capture has stopped. Transcribe still offers to continue in the background.
- Mode selection follows the visible circles during the fan-out. Releasing on the mic itself does not select a mode.
- The `.assistantpoc` debug variant is named **Utterlane Assistant POC** in the launcher and app permissions, and **Utterlane Assistant POC Text Input** for its accessibility service. Other build identities continue to use their existing labels.

## Runtime attempt 2026-12-13 (offline API 34 guest)

- Transport worked: the guest registered with a private ADB server on 5038; shared 5037 was never contacted and its listener PID stayed 16016.
- Both retained APKs installed after guest-local `verifier_verify_adb_installs=0` and `package_verifier_enable=0`; the installed `base.apk` SHA-256 values matched `b9bd9cc9…` and `f5f8c386…`.
- **Blocked by the guest's ARM64 translation.** The isolated `:assistant` process started, then thread `AssistantModel` died with `SIGILL` in `libndk_translation.so` (`ndk_translation::intrinsics::ConvertF16F32`) while executing the ARM64 Cactus bridge. The app failed closed: no tool call, no dialer, no text delivery, no call.
- Journey 2 (model → populated dialer) failed at the first evaluation. Journeys 1 and 3 (selector, cancellation, ordinary dictation) were not run because the run stopped at the model blocker.
- Do not use an x86_64 guest with NDK translation as evidence for this runtime. Real inference and the populated dialer require ARM64 hardware or a native ARM64 host.
- Evidence: `qa-artifacts/assistant-poc/runtime-evidence/check-20261213-retry/` holds the logcat with the SIGILL and tombstone header, installed paths and hashes, verifier readback and emulator log. The AVD was deleted, no matching processes remain, 5038 is closed and 5037 is unchanged.
- The earlier `assistantRuntimeDir` packaging and JVM checks still stand; they do not establish on-device inference.

## ARM64 guest attempt 2026-12-13

- The installed emulator (34.1.12.0) refuses ARM64 AVDs on this x86_64 host before boot: `PANIC: Avd's CPU Architecture 'arm64' is not supported by the QEMU2 emulator on x86_64 host.`
- The refusal is host-architecture based, so the installed ARM64 images (API 26, 27 and 29, all `google_apis/arm64-v8a`) cannot boot here. The AVD was deleted and no app was installed.
- A valid ARM64 witness requires ARM64 hardware or an ARM64 host; neither is available to this worktree. The x86_64 NDK-translation path is already ruled out by the SIGILL above.
- Evidence: `qa-artifacts/assistant-poc/runtime-evidence/check-20261213-arm64/emulator.log`.

## Try it

1. Install the signed `.assistantpoc` APK on compatible ARM64 Android. Open **Utterlane Assistant POC**; it has separate settings and models from the normal app. Needle 3 is included for command interpretation. Install a speech model separately in onboarding or in **Settings → Speech Model → Recognition model**. For an offline setup with an existing catalog model, select its exact variant and tap **Import from folder**, then choose the folder containing its original model filename. For example, **Moondream Parakeet Ultra · Q8_0** expects `parakeet-ultra-q8_0.gguf`. Wait for the import to finish; use **Load** if shown. The app's **Download model** button is an alternative during ordinary user setup with connectivity.
2. In **Settings → Voice input → Floating mic**, grant microphone and overlay permissions, and enable the floating mic. Open **Assistant call alias**, enter `my wife` and the number, then tap **Save alias**. In synthetic QA use `+1 202 555 0101` and never press Call. For normal Transcribe insertion into other apps, enable the separately named **Utterlane Assistant POC Text Input** accessibility service.
3. Default **Transcribe** types into the focused editor with its existing fallback. To switch, hold the floating mic still until two circular icons fan out, slide to the sparkle, then release. Selection does not record; the next tap opens the shared recording panel. Say “Call my wife” and tap the waveform to finish. A supported live result opens Android's dialer with the preconfigured number and leaves the Call button to the user. Select the microphone icon the same way, then tap the mic to dictate again. An immediate drag repositions the mic or reaches the dismiss target; a hold released away from either icon or cancelled preserves the current mode.
4. Try an unrecognized or negated utterance, dismiss an in-progress command, and try without the optional model bundle. None should open the dialer, type, or copy the command. The Assistant passes only final command text to its isolated worker. The alias number is stored outside automatic backup and does not go to the model. The command scratch transcript is not available in history or recovery. Original audio follows the app's local history/recovery controls; reviewing it does not replay the action. Dismissing an Assistant take checkpoints audio through recovery without submitting a transcribable command to the background queue.

## Build the local APK

Use the [normal pinned Android build inputs](../../development.md#build-from-source) and the existing Gradle cache. The build does not fetch the optional artifacts. With `assistantRuntimeDir` omitted, the APK contains the menu and isolated app routing; Assistant reports that the model is missing. To package the real local runtime, supply the following three exact files together in an existing local directory, under the listed basenames. Gradle rejects a mismatched SHA-256.

| Input | Upstream revision and asset | Bytes | SHA-256 |
|---|---|---:|---|
| `needle3.cact` | [Pinned model weights](https://huggingface.co/Cactus-Compute/needle3/blob/d6c7d6a2e9655505e0f8e23339356dd1705900eb/needle3.cact) | 35,335,380 | `c9d915eca282ed42d1a09b143b592adb4cc6744ffe2d294adf5cfc5548170c38` |
| `libcactus.a` | [Pinned Android ARM64 4.2.2 library](https://huggingface.co/Cactus-Compute/cactus/blob/7a7cdaecce37d83bea9060a1b8be81daba02c00c/releases/4.2.2/android-arm64/libcactus.a) | 3,455,054 | `c46f6455475f7af2c03490ad4f2723f5fe928c90096e1b23aaec4b00493b59ea` |
| `cactus.h` | [Pinned Android ARM64 4.2.2 header](https://huggingface.co/Cactus-Compute/cactus/blob/7a7cdaecce37d83bea9060a1b8be81daba02c00c/releases/4.2.2/android-arm64/cactus.h) | 1,878 | `79d1afac0ae2945590b55253de71a69c4e8ac79bd4e7d5d53bafd4ece36bab1b` |

Both use Apache-2.0. The optional bundle includes the license text. The [runtime manifest](https://huggingface.co/Cactus-Compute/cactus/blob/7a7cdaecce37d83bea9060a1b8be81daba02c00c/releases/4.2.2/manifest.json) declares source commit `c5cd318b12aa2aa18192977a0b4ebccc70772e2d`; no independent source-to-binary rebuild was established. This path is for local evaluation.

```powershell
.\gradlew.bat :app:assembleDebug "-PqaApplicationIdSuffix=.assistantpoc" --offline
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest "-PqaApplicationIdSuffix=.assistantpoc" "-PassistantRuntimeDir=C:\path\to\verified\inputs" --offline
```

The second command stores the weights uncompressed inside the APK and links the library into a separate JNI bridge in the APK. The bridge runs in a non-exported isolated process and refuses to load if that process has internet permission. It does not use cloud inference, supply a phone number to the model, or execute a tool returned by the model. Only the main app validates a single, grounded proposal and may start `ACTION_DIAL`.

## Android verification after approval

On the exclusively claimed synthetic guest, disconnect networking (airplane mode with Wi-Fi off), verify the APK identity, and run:

```powershell
adb -s VERIFIED_EMULATOR_SERIAL shell am instrument -w -e offlineAssistant true -e class 'io.github.lrq3000.utterlane.AssistantModelAndroidTest#offlineRuntimeCanGroundOneDialProposalAndRefuseAnUnrelatedUtterance' io.github.lrq3000.utterlane.assistantpoc.test/androidx.test.runner.AndroidJUnitRunner
```

That instrumentation exercises the real isolated model service with affirmative, negated, and unrelated text, then checks the exact dial intent without opening a dialer. It cannot prove the overlay, speech recognition, or activity launch. `AssistantSpeechAndroidTest` is an opt-in witness for the floating mic sequence with a pinned local speech model, synthetic PCM, a focused test editor and a clipboard sentinel. If speech input is unavailable, the separate `finalizedTextCanPopulateTheSystemDialer` test uses the real production command handler and isolated model with synthetic finalized text. Both are compile-checked, with runtime completion still outstanding. Stop at the populated dialer.
