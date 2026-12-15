# Floating microphone Assistant spike

**2026-12-15 verdict: the unchanged prototype launches offline on API 28, but its isolated Assistant process crashes during application startup, before model inference.** The three floating-mic journeys remain unverified. See the [API 28 run](#api-28-run-2026-12-15) for the application failure and separate test-environment limits.

This is a local debug prototype. It starts at the explicitly designated default-tracking commit `16910cbf31dd69000f83b87bf24e4f1058ce1c24` (version 2.7.0, code 242). The live default branch was one commit ahead at `22918bfaf30c96e6955a3af08e8808f166f50e17`. The public delta updates links, documentation, About/Settings links and matching tests, and version metadata to 2.7.1/243; it does not change the floating microphone, capture, queue, native pins, or debug application-ID mechanism. The spike does not pull or incorporate that delta.

## Model-enabled local build

- Use `qa-artifacts/assistant-poc/b9bd9cc98c51dd11da4e21d27e213ea299718d92a9ea28742881e87980308599/Utterlane-assistant-poc.apk` within the prototype worktree. APK Signature Scheme v2 verified; 116,600,906 bytes, SHA-256 `b9bd9cc98c51dd11da4e21d27e213ea299718d92a9ea28742881e87980308599`. The package is `io.github.lrq3000.utterlane.assistantpoc` version `2.7.0` (`242`), `arm64-v8a`.
- The package contains the pinned Needle 3 weights and Cactus JNI bridge. The app starts the model in a non-exported isolated process. The package has no direct-call permission. The offline test receipt `qa-artifacts/assistant-poc/model-enabled-receipt.md` records package and Android runtime evidence separately.
- The exact APK installed and cold-launched on a disconnected API 34 guest, with `arm64-v8a` as the app ABI. Host ADB interrupted the first attempt. The [subsequent run](#runtime-attempt-2026-12-13-offline-api-34-guest) reached the native bridge.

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
- This guest failed during ARM64 translation. That failure does not establish whether a different translation layer can run the model.
- Evidence: `qa-artifacts/assistant-poc/runtime-evidence/check-20261213-retry/` holds the logcat with the SIGILL and tombstone header, installed paths and hashes, verifier readback and emulator log. The AVD was deleted, no matching processes remain, 5038 is closed and 5037 is unchanged.
- The earlier `assistantRuntimeDir` packaging and JVM checks still stand; they do not establish on-device inference.

## ARM64 guest attempt 2026-12-13

- The installed emulator (34.1.12.0) refuses ARM64 AVDs on this x86_64 host before boot: `PANIC: Avd's CPU Architecture 'arm64' is not supported by the QEMU2 emulator on x86_64 host.`
- The refusal is host-architecture based, so the installed ARM64 images (API 26, 27 and 29, all `google_apis/arm64-v8a`) cannot boot here. The AVD was deleted and no app was installed.
- This rules out a native ARM64 guest with that emulator on this host. A translated guest is a separate compatibility test.
- Evidence: `qa-artifacts/assistant-poc/runtime-evidence/check-20261213-arm64/emulator.log`.

## API 28 run 2026-12-15

The private evidence directory is `qa-artifacts/assistant-poc/runtime-evidence/20261215-api28/acceptance/`. The retained app and test APKs were used without rebuilding, changing the manifest or overriding the reported API. The guest was `agent-assistant-30faa3baf5`, index 2, serial `127.0.0.1:5559` verified against the instance's live forwarding rule, private ADB server 5038. On emulator 9.5.39.0 the readiness checks took 52.78 s: `sys.boot_completed=1`, `pm path android` returned `package:/system/framework/framework-res.apk`, API 28, x86_64, ABI list `x86_64,x86,arm64-v8a,armeabi-v7a,armeabi`. `ro.dalvik.vm.native.bridge=libnb.so` and `ro.dalvik.vm.isa.arm64=x86_64`. The ARM64 translator logged successful initialization (`9.0.7a_z.38597 RELEASE`) for both isolated processes. See `transport.json`, `guest.json` and `logcat.txt:1205,1256,2146,2186`.

Both guest-local verifier settings read back `0` during `adb push` and `pm install -r -t` and were restored afterward. The installed `base.apk` hashes matched the retained files (`installed-app.json`, `installed-tests.json`):

- `io.github.lrq3000.utterlane.assistantpoc` 2.7.0 (242), minSdk 26, targetSdk 36, `primaryCpuAbi=arm64-v8a`: `b9bd9cc98c51dd11da4e21d27e213ea299718d92a9ea28742881e87980308599`.
- `io.github.lrq3000.utterlane.assistantpoc.test`: `f5f8c386bc07b7546e95c88f3d02737380e003ea4eb048c15d663b932c4decd7`.

The batch ran inside the guest because disabling Wi-Fi interrupted host ADB. The shell lacked permission to broadcast `AIRPLANE_MODE`; the check waited for `airplane_mode_on=1`, `wifi_on=0`, `mobile_data=0` **and** `Active default network: none` before launching. `HomeActivity` returned `Status: ok` (`offline.txt:2`, `guest.txt`, `launch.txt`, `package-launched.txt:174–177,220`). After the batch stopped the app, Wi-Fi was restored and one scoped reconnect retrieved the receipts. The host transport timeout was separate from the test failure.

### Confirmed failure

The real `offlineAssistant` test below ran once and failed once. The system started `:assistant` (PID 5187) and automatically restarted it (PID 5373). Both reported `SystemServiceRegistry: No service published for: user` followed by `FATAL EXCEPTION: main`: `Unable to instantiate application io.github.lrq3000.utterlane.UtterlaneApp`. `ContextImpl.getSharedPreferences` invoked `UserManager.isUserUnlockingOrUnlocked(int)` on a null reference. `UtterlaneApp.attachBaseContext` (`UtterlaneApp.kt:31`) calls `AppLanguage.wrap` → `configuration` → `selected` (`AppLanguage.kt:22,26,18`) before the existing secondary-process guard in `onCreate` (`UtterlaneApp.kt:104–112`). The isolated service never reached JNI. The caller timed out after 20,000 ms (`logcat.txt:1804–1831,1892,2431–2456`, `crash.txt:1–48`, `model.txt:4,24–25`).

There was no `SIGILL`, `Fatal signal`, `libndk_translation`, `libutterlane_assistant` or `AssistantModelQA` output in the captured log (`logcat.txt`, SHA-256 `5d4b26ea6158753e18cf8f8dcc6a441d5d561e98e2bc7df1a90f567e9c539fff`). Whether this translator can run the model is unknown. The first proposed fix is to skip UI language preference access in the isolated process before context wrapping and during configuration refresh, preserving isolation. On a separately approved build, check that the main app still honors the selected language and rerun the text-only test first. Increasing the timeout would not prevent the startup exception.

### Journey evidence and open checks

| Required journey | Result | Remaining evidence |
|---|---|---|
| 1. Hold, slide, release off-target, change icon, then tap for the shared panel | Not run after the model failure (`stages.txt`, `exit.txt`). | Observe selection without recording and the next tap. The retained speech test uses API 29 `WindowInspector.getGlobalWindowViews()` at `AssistantSpeechAndroidTest.kt:182`; its selection helper does not explicitly test off-target release. |
| 2. Synthetic “Call my wife” → validated local alias → populated `ACTION_DIAL` | Text prerequisite failed on the first evaluation (`model.txt`, `exit.txt`: `model status=14`). The spoken journey did not run. No dialer launch or call. | Affirmative, unrelated and negated results are unknown. Independently, resolving `ACTION_DIAL` with the synthetic `tel:` URI returned `No activity found` (`dial-handler.txt`). A populated-dialer test needs a guest with a handler. |
| 3. Cancel without paste, clipboard change, autosave, partial or replayed action; switch back and dictate | Not run. No privacy or ordinary insertion claim follows from the crash. | The host speech model and synthetic WAVs matched their pins, but guest staging failed the first digest check for Ultra Q8 (`fixture-error.txt`). The helper did not record the returned digest or stage the WAVs. This did not affect the text-only test. Verify the staged model and PCM first, then check editor, clipboard, history, queue, replay and Transcribe insertion. |

This run establishes neither Android 10+ foreground-service behavior nor native ARM64 compatibility. `retirement.json` and `after.json` record player 75924 and VM 81552 exited, guest storage and registration removed, and private server 49756 closed at 11:58:26 UTC. Earlier setup attempts in the parent directory, `runtime/` and `guest-local/` ended before APK installation; each has its own retirement receipt. Protected indexes 0 and 1 remained in inventory and shared ADB 5037 retained PID 16016.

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

On the exclusively claimed synthetic guest, verify the installed APK hashes and disconnect networking. Run the following only if the verified private transport stays available offline. If disabling Wi-Fi breaks ADB, run the `am instrument` portion inside the guest after checking there is no active default network, and save output there for retrieval after the app stops. See `submitted.sh` in the API 28 evidence for the exact invocation.

```powershell
adb -P VERIFIED_PRIVATE_PORT -s VERIFIED_EMULATOR_SERIAL shell am instrument -w -e offlineAssistant true -e class 'io.github.lrq3000.utterlane.AssistantModelAndroidTest#offlineRuntimeCanGroundOneDialProposalAndRefuseAnUnrelatedUtterance' io.github.lrq3000.utterlane.assistantpoc.test/androidx.test.runner.AndroidJUnitRunner
```

That instrumentation first checks the affirmative model output and exact dial intent without opening a dialer, then checks unrelated and negated text. It cannot prove the overlay, speech recognition, or activity launch. `AssistantSpeechAndroidTest` is an opt-in witness for the floating mic sequence with a pinned local speech model, synthetic PCM, a focused test editor and a clipboard sentinel. If speech input is unavailable, the separate `finalizedTextCanPopulateTheSystemDialer` test uses the real production command handler and isolated model with synthetic finalized text. Both are compile-checked, with runtime completion still outstanding. Stop at the populated dialer.
