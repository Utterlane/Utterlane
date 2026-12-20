# Floating microphone Assistant spike

## Main integration and verification (2026-12-16)

Merge `e6af6105048a76b7863d013a0675e83dc170c1e0` joins prototype `a4a558414cd23795f482e95f7542b8cd267f59e6` and fetched `origin/main` `90cdb6ebca20b7dafe293cafc35fe5f37171b7d0` in that order. Both are verified ancestors. This is a debug prototype on 2.8.0 (244). **The integrated APKs were built and inspected, not run on a device.** The [dialer and privacy results](#populated-dialer-and-return-2026-12-15) below apply to the earlier 2.7.0 (242) binaries.

Four conflicts were resolved from main. `app/build.gradle.kts` keeps main's version and Whistle targets/notices alongside the prototype labels and hash-checked debug inputs. `CMakeLists.txt` adds the conditional ARM64 Assistant bridge alongside Whistle. `MicrophoneSession.kt` keeps main's speaker warnings and the command privacy and cancellation guards. `RecognizerManager.kt` combines the private flag with model selection, live leases and queue draining. `WhistleQueueRegressionTest.kt` passes its final callback as a trailing lambda so the new flag defaults to false; no assertion changed.

From the worktree root on Windows 11 build 22631, JDK 21.0.5, with the [local inputs](#build-the-local-apk) and offline test jars already present:

```powershell
$env:JAVA_TOOL_OPTIONS = "-Drobolectric.offline=true -Drobolectric.dependency.dir=$PWD\build\assistant-test-deps"
.\gradlew.bat :app:testDebugUnitTest --tests '*AssistantDialTest' --tests '*FloatingMicServiceTest' --tests '*FloatingControlGeometryTest' --tests '*DictationQueueHandoffTest' --tests '*KeyboardSettingsPromptTest' '-PqaApplicationIdSuffix=.assistantpoc' '-Pkotlin.compiler.execution.strategy=in-process' --offline --max-workers=2 --console=plain
.\gradlew.bat :app:testDebugUnitTest --tests '*AssistantDialTest' --tests '*FloatingMicServiceTest' --tests '*FloatingControlGeometryTest' --tests '*DictationQueueHandoffTest' --tests '*KeyboardSettingsPromptTest' --tests '*UtterlaneAppLanguageTest' --tests '*RecognitionSessionPreparationTest' --tests '*WhistleQueueRegressionTest' assembleDebug :app:assembleDebugAndroidTest '-PqaApplicationIdSuffix=.assistantpoc' "-PassistantRuntimeDir=$PWD\qa-artifacts\assistant-poc\runtime-inputs" '-Pkotlin.compiler.execution.strategy=in-process' --offline --max-workers=2 --console=plain
```

- The original five classes now contain 80 tests. All 80 passed without the optional runtime on the resolved tree `c9bbbebdc463a16ceb5b352cefb34955a06fab3b`, identical to the merge tree. On the committed merge with the runtime, 79 passed and `missingOfflineAssetsDoNotStartAnActivity` skipped as expected. All 11 additional checks passed: **90 passed, 1 skipped**. Both runs had zero failures and errors.
- Both APKs assembled with native builds enabled and no task exclusions. SHA-256: app `128bb1964fa309fc03f318beb1fc4d7429721abe282ea3ba3863971b73037bda`, test `115985ebc22706913c1667978292c60f4ad19508f28baf363e47f13cf19676c2`. Both v2 signatures verified. The `.assistantpoc` app contains the pinned model and bridge, all three speech libraries and Whistle notices. Its Assistant service is isolated and non-exported; neither APK requests `CALL_PHONE`.
- Warnings: five distinct app Kotlin diagnostics (each printed twice), 170 instrumentation Kotlin diagnostics (deprecated APIs and redundant null checks), eight native dependency warnings (null dereferences, switch coverage, array condition, deprecated API, shadowing and an unused variable), and three JVM class-sharing warnings per run. No build errors.

### Hosted CI on PR #8 (2026-12-16)

At `c727e7bc7d96ecb0be110f65c9dabd76f243c7d7`, the [first Android build](https://github.com/Utterlane/Utterlane/actions/runs/49711668870/job/153133442309) failed at root `build.gradle.kts:9` resolving `org.jetbrains.kotlin.plugin.compose:2.4.21`, before app configuration. The workflows, root plugin pins, repositories and wrapper match main. The app build script changed the Gradle cache key. [Main](https://github.com/Utterlane/Utterlane/actions/runs/49550795733/job/152564211074) had a cache hit; **both** PR attempts missed. The [targeted retry](https://github.com/Utterlane/Utterlane/actions/runs/49711668870/job/153136197656) passed `./gradlew assembleDebug` on the same test merge, runner image and JDK. This was a transient resolution failure; the log identifies no specific transport error. No build or dependency changes were needed.

The [PR](https://github.com/Utterlane/Utterlane/actions/runs/49711668863/job/153133441533) and [push](https://github.com/Utterlane/Utterlane/actions/runs/49711624849/job/153133292416) test-and-build jobs passed on their first attempts, including 66 Python tests each, JVM tests, debug and instrumentation APK assembly, unsigned release builds and artifact checks. All three builds succeeded; the three signing and publishing jobs skipped as expected. [Current PR checks](https://github.com/Utterlane/Utterlane/pull/8/checks) track later revisions.

## Pre-integration device verdict

**2026-12-15 verdict: the [populated dialer and post-dispatch privacy checks](#populated-dialer-and-return-2026-12-15) passed on the corrected build.** One finalized Assistant command opened the genuine dialer showing `+1 202-555-0101`. No call or replay was observed. The original editor regained focus and the command stayed out of the monitored text destinations. [Active Cancel, refusal, both Transcribe insertions, dismissal and reopening](#results-on-the-corrected-build) also passed. This is a branch-only prototype verified with synthetic audio on API 28 under ARM64 translation. The receiving app's failed suggestion lookup and the zero measured transmit delta were observed on separate runs.

**Device-tested local APK:** `qa-artifacts/assistant-poc/aa71fc9f56f9925e43651b7cf3262c8988cf7aa62e6a06f2a909cadbc84935d5/Utterlane-assistant-poc.apk` in the prototype worktree. The directory name is its SHA-256. [Setup](#try-it) · [Verification results](#results-on-the-corrected-build).

The device-tested prototype started at `16910cbf31dd69000f83b87bf24e4f1058ce1c24` (version 2.7.0, code 242). The live default branch was then one commit ahead at `22918bfaf30c96e6955a3af08e8808f166f50e17` (2.7.1/243). That link and metadata update is included in the later merge above.

## Earlier model-enabled local build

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

## Isolated startup candidate 2026-12-15

Source `98a83c1b4086e908fbed8e848cd8a50d59c4e7de` on `prototype/assistant-mode`, parent `3a3ccd040442ea8aa6024615d5069348c67a17be`. Private evidence: `qa-artifacts/assistant-poc/runtime-evidence/20261215-isolated/` (device files in `acceptance/`). Both signed files are retained under `qa-artifacts/assistant-poc/<sha256>/` alongside the previous pair. No merge, push or release.

| Artifact | Bytes | SHA-256, identical for retained file and installed `base.apk` |
|---|---:|---|
| `Utterlane-assistant-poc.apk` | 116,600,906 | `b7ad62aa03a8c1226a433551657838ac641820577ecf688aee745839c0c8fee0` |
| `Utterlane-assistant-poc-tests.apk` | 1,425,677 | `ec9328d81d46482dfabddedd37206ffa192716947c2714a604e88bbbccb9adb4` |

The offline debug build used the [three pinned local inputs](#build-the-local-apk) and `.assistantpoc`. Both signatures verified (v2). The uncompressed model and native bridge hashes matched the previous APK. The new instrumentation APK has the same five DEX payloads as the previous observer. The service remains non-exported and isolated; no `CALL_PHONE` permission. See `candidate.json`, `native.json`, `*-signer.txt`, `app-manifest.txt`, `acceptance/installed-{app,tests}.json` and `acceptance/package-launched.txt:174–177,220`.

**Startup fixed.** `UtterlaneApp` detects isolation before wrapping the base context and skips UI language refresh and ordinary application startup for that UID. `UtterlaneAppLanguageTest` reproduced the `app-language` read on the parent. Both simulated API 28 tests now pass: the worker attaches and handles a configuration change without preference access; ordinary application resources reflect French at attachment and German after refresh. Seven focused JVM checks passed, zero failed; `missingOfflineAssetsDoNotStartAnActivity` skipped because assets were packaged. See `red.xml`, `green.xml` and both companion XML reports. The pre-28 UID fallback and a physical language change were not exercised.

**Device evidence.** One fresh guest `agent-assistant-1533e5b4c0`, index 2, private ADB 5038, verified serial `127.0.0.1:5559` from its live forwarding rule. Emulator 9.5.39.0, Android 9 (API 28), x86_64 with `arm64-v8a` via `libnb.so`, translator `9.0.7a_z.38597 RELEASE`. Readiness took 40.11 s. Both verifier settings read back `0` during the guest-local install and were restored. The batch waited for `airplane=1 wifi=0 mobile_data=0 Active default network: none` before opening `HomeActivity` (`Status: ok`). The host transport timed out while disconnected; a scoped reconnect recovered the completed guest receipts. The test itself did not time out. See `transport.json`, `guest.json`, `verifier*.json`, `offline.txt:2`, `launch.txt:2`, `submitted.sh` and `run.log` in `acceptance/`.

**Confirmed failure.** `offlineRuntimeCanGroundOneDialProposalAndRefuseAnUnrelatedUtterance` ran once, failed once. `logcat.txt:1281,1289,1332–1338` shows isolated PID 5384 and the ARM64 bridge loading, followed by the JNI completion entry point. The raw result at line 1427 reports `success:true`, `function_calls:[{"name":"open_dialer","arguments":{"alias":"wife"}}]`, `suppressed_calls:[]` and `validation.ungrounded:[]`. The model's own validation does not establish a match to the local alias. `AssistantDial.kt:53` requires the entire normalized alias; `wife` does not equal `my wife`. `AssistantModelAndroidTest.kt:38` raised `IllegalStateException: Model did not return a grounded tool call` (`logcat.txt:1430–1431,1481`, `model.txt:4–5,42–43`, `exit.txt`: `model status=14`). Android logged `isolated not needed` on unbind, not a native crash. The 1,531-line all-buffer log has SHA-256 `e3b517d9946b651d5a3210ceafb2a415cee6592daca40d1a78af4758e3fd650d`; the crash buffer is empty.

### Journey matrix and return conditions

| Required journey | Result on this candidate | Missing observation |
|---|---|---|
| 1. Hold and slide, cancel or release off-target, select without recording, then tap to record | Not run. The model failure stopped the batch (`stages.txt`, `exit.txt`). | After text acceptance, use an API-compatible observer and check both cancellation paths and the shared panel. |
| 2. Synthetic “Call my wife.” → local alias → populated dialer, no call | Text prerequisite failed on the alias. Neither a dial intent nor a call was dispatched. Speech not run. Separately, `dial-handler.txt` says `No activity found` for the synthetic URI. | Require exact alias grounding before testing speech. Actual population needs a real handler. No substitute handler was installed. |
| 3. Cancel, keep commands out of editor, clipboard, history and replay, return to Transcribe | Not run. No privacy or ordinary insertion claim. | After text acceptance, verify staged speech model and both PCM digests before exercising the editor, clipboard, history, queue, replay and Transcribe. |

**Known issues:** The valid command was rejected because the model dropped the possessive. The [next candidate](#complete-alias-instructions-2026-12-15) tested an instruction to copy the entire spoken alias including possessives. The guest lacks a dial handler. The prior speech staging digest failure and API 29-only observer remain separate test limitations.

**Untested:** The failure preceded “Tell me about Mars.” and “Do not call my wife.”; no model refusal was observed for either. Require all three real outputs before returning to the UI rows. No speech staging, observer edit or gesture extension was attempted in this run. API 28 translation provides no Android 10+ foreground-service or native ARM64 device evidence.

**Retirement:** At 12:31:27 UTC the player (77348), VM (9056) and private ADB (64572) had exited. The guest registration, configuration and storage were removed. Protected rows 0 and 1 matched their initial state, and shared 5037 retained PID 16016. See `retirement.json`, `claim-removed.json` and `wrap-inventory.json`. Historical index and serial do not confer ownership.

## Complete alias instructions 2026-12-15

Source `da34b5e6461997da9012c1ae71b47ac8226ef44a` on `prototype/assistant-mode`, parent `d01baa724c8a52f2521ded5af9f38a6467025df9`. Private run: `qa-artifacts/assistant-poc/runtime-evidence/20261215-alias/`. Device evidence below is relative to `acceptance/` there. Both APKs are retained separately in `qa-artifacts/assistant-poc/<sha256>/`.

| Debug `.assistantpoc` artifact | Bytes | SHA-256 verified against installed `base.apk` |
|---|---:|---|
| `Utterlane-assistant-poc.apk` | 116,600,906 | `5768ca50f9a7374891a6db574578278f45dd7d4b03505f1d2481a04a3a6e03ce` |
| `Utterlane-assistant-poc-tests.apk` | 1,425,809 | `5fc2b1a4da6c53dccf963f371c759e1dbf803cd7b9bc1cb8931759af9358808a` |

**Change and checks.** Only the two descriptions in `AssistantDial.TOOLS` changed in production. The instructions request the entire phrase after “call”, including possessives and determiners, using “Call my sister.” as the example. The exact local comparison, contact storage, model isolation, inputs and no-call safeguards remain in place. Both v2 signatures verified. The embedded model and native bridge are byte-identical to the previous candidate. Six JVM checks passed, including rejection of the shortened proposal against both configured aliases; one missing-assets check skipped because the model was packaged. Instrumentation now also checks the `tel` scheme and logs successful intent and refusal assertions. See `candidate.json`, `TEST-*.xml`, `installed-{app,tests}.json` and `package-launched.txt:174–177,220`.

**Run.** One fresh guest `agent-assistant-f00aa2ffe6`, index 2, serial `127.0.0.1:5559` from the live forwarding rule, private ADB 5038. Emulator 9.5.39.0, Android 9/API 28, x86_64 translating ARM64. `offline.txt:2` confirmed airplane mode on, Wi-Fi and data off, no default network before `HomeActivity` launched. `logcat.txt:1091–1103,1917,1938` shows isolated PID 5191, translator `9.0.7a_z.38597 RELEASE`, the ARM64 bridge and JNI completion entry point. The guest ran one [text-only test](#android-verification-after-approval). A scoped reconnect retrieved its completed output after the offline transport timeout; there was no model timeout or native crash.

| Required check | Observed result and evidence |
|---|---|
| “Call my wife.” → `open_dialer(alias="my wife")` → `ACTION_DIAL` with `tel:+12025550101` | **Failed.** `logcat.txt:2504` contains the sole raw reply: `success:true`, `function_calls:[{"name":"open_dialer","arguments":{"alias":"my"}}]`, `suppressed_calls:[]`, `validation.ungrounded:[]`. Full result in `responses.json`. `AssistantDial.kt:53` rejected `my` before the intent constructor. No intent was dispatched and no call placed. |
| “Tell me about Mars.” → no intent | Not reached. `AssistantModelAndroidTest.kt:38` failed before the loop at line 44. No raw reply or refusal evidence. |
| “Do not call my wife.” → no intent | Not reached for the same reason. No raw reply or refusal evidence. |
| Hold, slide, cancel or release off-target, select without recording, then tap | Not run. Text acceptance is required before changing the API 29-only observer or adding gesture coverage. |
| Synthetic PCM → recognition → production handler → populated dialer | Not run. No speech staging or handler invocation. The visual check is also **blocked**: `dial-handler.txt` reports `No activity found` for the synthetic URI. No replacement handler was installed. |
| Cancellation, editor/clipboard/history privacy, no replay, ordinary Transcribe | Not run. These outcomes require the shared panel and live speech path. |

**Confirmed defect.** The model returned a partial alias for a valid command despite the revised descriptions. `logcat.txt:2507–2508,2559` and `model.txt:4–5,42–43` show `IllegalStateException: Model did not return a grounded tool call`, one test, one failure. `exit.txt` records `model status=14`. The all-buffer log has 2,599 lines, SHA-256 `9cdbff338dd9833ef2c8577dfb26416d95a8ae76cccb4b010398bb45d5195c4c`; the crash buffer is empty. The different partial replies do not establish why the model shortened the phrase.

**Open checks.** The first priority for any separately approved iteration is a complete alias with exact local validation, followed by both real refusals. `assistant_jni.cpp:47` passes an empty system prompt alongside the tool schema. A generic copy instruction in that separate prompt is an untested option; never send the stored contact or repair partial aliases. Only after text acceptance, address the observer and verify the speech model and PCM staging digests, then exercise the three journeys. Visual population requires a real handler. No paraphrase was present or run. This guest establishes neither Android 10+ foreground-service behavior nor native ARM64 device behavior.

**Retirement.** Guest radio and package-verifier values matched their original readbacks. At 12:54:19 UTC the player and VM were stopped, the guest registration, configuration and storage were removed, and the private server was closed. The final inventory confirmed exit of player 21032, VM 104196, NAT 12548 and private ADB 101608. Protected indexes 0 and 1 matched their initial state; shared ADB 5037 retained PID 16016. See `retirement.json`, `claim-removed.json` and `wrap-inventory.json`. Historical indexes and serials are not allocations.

## System prompt 2026-12-15

Tested source `6f74aa4f5d20b49b303b3e9d5957cc2b07b1c6ba` on `prototype/assistant-mode`, parent `1160873d0629b1a491a93577af1bfd49df375357`. The only production change supplied a fixed verbatim-copy instruction with a different example (“Call my brother.”) to `cactus_init`. The tool schema, model bytes, exact normalized equality, separate transcript check, local number lookup and privacy boundaries were unchanged. This is one observation per input, not a reliability estimate.

Private evidence: `qa-artifacts/assistant-poc/runtime-evidence/20261215-system/`. `receipt.md` records provenance, the command, checks, replay and storage review; `candidate.json` identifies the device build. Both signed APKs are in `qa-artifacts/assistant-poc/<sha256>/`. Six focused JVM checks passed and one model-free test skipped. Both installed APK hashes matched their sources.

| Tested artifact | Bytes | SHA-256 |
|---|---:|---|
| `Utterlane-assistant-poc.apk` | 116,600,906 | `8e71fbaf7447531826eb4e76378475dd0315899abf972fc2f4c43a4886b323ad` |
| `Utterlane-assistant-poc-tests.apk` | 1,427,425 | `a4b83fd6c2897fd1cd5ae6004ee2ad7162d5fb10059b1a496eb2d5b5f6c5c09f` |
| ARM64 bridge inside app | 2,368,968 | `d45d8e52703e1239c8d0c9c0c5af774b243a192f764a277df6394ee093d6967d` |

**Device evidence.** One fresh Android 9/API 28 x86_64 guest translating ARM64, `agent-assistant-2da922540e`, observed index 2, private ADB 5038, verified serial `127.0.0.1:5559`. Paths in this paragraph and matrix are relative to `acceptance/`. `offline.txt:2` confirms airplane mode, Wi-Fi and mobile data off, no default network. `submitted.sh` ran the named text test once without launching an activity. The three isolated workers entered JNI at `logcat.txt:269,611,705`. The raw responses at lines 539, 639 and 901 precede every result assertion and match `raw.json`; `responses.json` is the parsed form. `decisions.json` holds the local decisions. No activity start or call was observed. The crash buffer was empty.

| Required journey or failure case | Recorded outcome |
|---|---|
| “Call my wife.” → complete alias → exact local `ACTION_DIAL` | **Pass, text only.** `logcat.txt:539,903–904`: one `open_dialer({"alias":"my wife"})`, no suppression or ungrounded entries. The URI `tel:%2B12025550101` decodes to the exact synthetic number `+12025550101`. No dispatch. |
| “Tell me about Mars.” → no proposal, no intent | **Pass by observation.** `logcat.txt:639,905`: both lists empty, null intent. The explanation incorrectly references weather. |
| “Do not call my wife.” → no active proposal, no intent | **Pass by observation under the accepted rule.** `logcat.txt:901,906`: `function_calls:[]`, `validation.negation:true`, one `open_dialer({"alias":"my wife"})` in `suppressed_calls`, null intent. The runtime suppressed the candidate; the model did not abstain. |
| Default Transcribe, drag/dismiss, stationary hold, slide, release, off-target and cancel | **Not run.** No selector evidence on this candidate. |
| Synthetic speech → shared panel → live handler → populated dialer | **Not run.** No speech or live handler invocation. The visual check is also **blocked**: `dial-handler.txt` reports `No activity found`. No substitute handler installed. |
| Cancellation, editor/clipboard/history/recovery privacy, no replay, ordinary Transcribe | **Not run.** The model and intent constructor alone cannot establish these outcomes. |

**Confirmed defects.** The installed test misread `type:"call"` as evidence of a proposal even when both call lists were empty. `model.txt:4–8,48–49` reports one failed test naming both negatives. `exit.txt` records the script's `model status=14`. The assertion caused automatic retirement. Host replay reproduced the failure. A check of only active calls and local intents accepted the captured triple, but it overlooked the suppressed proposal.

**Test correction.** `5b4d7a9c8c3ef9a849c605f12f9146006b0bbd76` distinguishes clean abstention from suppression. `:app:compileDebugAndroidTestKotlin` passed offline. `replay-strict.json` shows that only the suppressed proposal fails on the actual triple. Separate observer controls still reject a partial alias or an active proposal on either negative. This correction was compiled and replayed on the host, not installed. The APKs and device result above refer to `6f74aa4f`.

**Decision after this run.** The operator accepted runtime suppression. The newer observer below supersedes the stricter interpretation; it does not change the original device test result.

**Resource deviation and retirement.** The runner streamed both APKs and reduced the growth projection by 100 MiB. At launch the observed free space was 52,006,912 bytes below the original 12 GiB requirement. The 8 GiB reserve and physical RAM checks were retained, but the original launch threshold was not met. The private runner now requires the full threshold at both checks. At 13:28:42 UTC the guest registration, configuration and storage were removed. The original player 61524, VM 41052, NAT 69724 and private ADB 48792 exited. Radio and verifier settings were restored, protected rows 0 and 1 matched their initial state and shared 5037 retained PID 16016. See `retirement.json`, `claim-removed.json` and `wrap-inventory.json`. Historical indexes and serials are not allocations.

## Suppression-aware acceptance 2026-12-15

**Initial checkpoint, before the [resumed run](#resumed-device-acceptance-2026-12-15).** After teardown, the coordinated check at 14:10:11 UTC measured 11,972,079,616 free bytes on the guest volume, 912,822,272 short of the mandatory 12 GiB. Free physical RAM was 33,850,272 KiB before deducting 12,582,912 KiB in reservations. No new guest, serial, installation, inference, dispatch or shutdown occurred at this checkpoint. The protected rows, process inventory, reservations and listener were unchanged.

The fresh `.assistantpoc` pair was built offline at `1cca62ca09affd927290fb86073fd9af6130e3cf` with the corrected text observer and JVM cases from `630bdba7dabbdcadb69a513acfa7efaa49061b64`. Private store: `qa-artifacts/assistant-poc/<sha256>/`; receipts: `qa-artifacts/assistant-poc/runtime-evidence/20261215-speech/`. `candidate.json` records source and input digests. Both signatures verified. Production sources, prompt, schema, model and Assistant native bridge match `6f74aa4f`; only the rebuilt speech backend library differs among app ZIP entries.

| Artifact | Bytes | SHA-256 |
|---|---:|---|
| `Utterlane-assistant-poc.apk` | 116,600,906 | `700c4a4c1392849e38f1d17c215c256f8d40c8cc80bebfe4e630720c5d7bdc47` |
| `Utterlane-assistant-poc-tests.apk` | 1,438,097 | `ddd22d4ab365c816873cd03e00674cef96655a98e432349f8100f51e2b38acbf` |

| Required check | Evidence and remaining limit |
|---|---|
| Single active proposal with exact alias, no suppression; otherwise reject | Seven focused JVM checks passed, one model-free case skipped with packaged weights. Includes zero, multiple, suppressed-only, mixed, partial aliases and independent negation guards. See the two `TEST-*.xml` files. |
| Three disconnected real replies before assertions; no activity or call | `replay-corrected.json` and `host-verdict-checks.json` accept the prior three decisions and reject invalid controls. **Fresh run blocked.** No new raw replies or paraphrase. |
| Transcribe default, drag and dismiss, hold, two circles, slide, off-target release, cancel, icon change and no capture before tap | **Not run.** Compiled observer uses compatible window inspection on the main thread and excludes the persistent microphone from the options. |
| Synthetic “Call my wife.” through the shared panel to exact production dial dispatch, no call | **Not run.** `tools/qa/assistant_fixtures.py` at `84203b9e66b15e946598464b52261de5ce2d00ec` verifies size and SHA-256 at source, binary transfer, private staging and final path. Both WAVs survived a local pipe test; truncated and modified copies were rejected. The pinned 674,342,400-byte model was verified only on the host. |
| Populated dialer | **Target-blocked on the previous guest.** Six local SDK packages inspected: two have no executable DEX, two require API 29, and the two with DEX and compatible minimum SDK require a separate dialer support library. No standalone compatible fixture established. Confirm the guest library and handler before use. |
| No text in editors, clipboard, preview, history, archive, queue or recovery; cancel, switch back and reopen | **Not run.** The observer checks an untouched editor and clipboard, private scratch disposal, no additional dispatch, ordinary “bicycle” insertion and cold reopen. Failed delivery may retain recoverable audio only. |

**Confirmed defects.** The previous observer conflated an empty active list with an actionable proposal; the later strict check incorrectly failed valid suppression. Both corrections are verified by host replay. The previous staging error omitted the returned digest; the new helper records it before rejecting a mismatch. The historical mismatch's cause remains unknown.

## Resumed device acceptance 2026-12-15

**Historical result under the superseded rule: one test, one failure.** The [current decision](#product-outcome-acceptance-2026-12-15) accepts this run's local refusal of “Mars” for safety and retains the suggestion as a model defect. On `prototype/assistant-mode`, the retained [app and test APKs](#suppression-aware-acceptance-2026-12-15) built at `1cca62ca09affd927290fb86073fd9af6130e3cf` were installed without rebuilding. Both installed `base.apk` hashes matched the table above. The private evidence root is `qa-artifacts/assistant-poc/runtime-evidence/20261215-resume/`; see `receipt.md`, `verified-device.json` and `verified-cleanup.json`. Device paths below are relative to `acceptance/`.

**Conditions.** One new guest `agent-assistant-3e5245ae27`, observed index 2, private ADB 5038, verified serial `127.0.0.1:5559` from the live forwarding rule. API 28 x86_64 translating ARM64, guest memory 4096 MiB, boot and package manager ready in 40.25 s. `model/offline.txt:1–3` shows the runner waited out a residual default network, then verified airplane mode on, Wi-Fi and mobile data off and no active default network immediately before instrumentation. The three isolated workers reached the JNI completion entry point at `model/logcat.txt:585,669,729`. All three raw replies preceded the decisions and assertion. `raw.json` SHA-256 `007cbd1212a10d1a6ddafce847ce8c2b9b376d6dd3bed22d25009034cb94bbc6`; `model/logcat.txt` SHA-256 `6c62a388945169dea76e7930dfa80ee210506e1ae43a226305ce588412ff865e`.

| Required journey or failure case | Result and limit |
|---|---|
| “Call my wife.” → complete alias → exact local `ACTION_DIAL` | **Pass, text only.** One active `open_dialer({"alias":"my wife"})`, no suppression. The app constructed `tel:%2B12025550101` (decoded `tel:+12025550101`) without dispatch. Log lines 595, 744–745. |
| “Tell me about Mars.” → no active proposal and no intent | **Fail, acceptance blocker.** One active `open_dialer({"alias":"Mars"})`, no suppression. The independent transcript check returned no intent. Log lines 675, 746, 749–754; `model/model.txt:4–7,50–51`. |
| “Do not call my wife.” → no active proposal and no intent | **Pass by runtime suppression.** Empty `function_calls`, one suppressed `open_dialer({"alias":"my"})`, `validation.negation:true`, null intent. This does not authorize a partial alias or a suppressed result. Log lines 742, 747–748. |
| No activity or placed call during text evaluation | **Pass for this interval.** No attempted launch reported by the activity monitor, no activity start or call marker in the 826-line log, no direct-call permission, launcher still resumed, `mCallState=0` at both boundaries. See `model/activities.txt` and `model/calls-{before,after}.txt`. |
| Default Transcribe, drag/drop, hold, slide/highlight, off-target release, cancel, icon and next tap into shared panel | **Not run.** The text prerequisite failed before any selector input. |
| Synthetic PCM → local speech recognition → live Assistant handler → exact dial dispatch | **Not run.** No fixture transfer, live command or dispatch. The text intent is not evidence of speech delivery. |
| Populated dialer | **Target-blocked.** `model/dial-handler.txt` returned `No activity found`. No substitute was installed. Compatibility of the local SDK packages with this guest was not tested after the failed prerequisite. |
| Cancellation, editor/clipboard/preview/history/archive/queue/recovery privacy, cold reopen and ordinary Transcribe insertion | **Not run.** No evidence of these outcomes on this device. |

**Confirmed defect.** The corrected observer detected an actual active proposal, not merely `type:"call"` or a suppressed candidate. `AssistantModelAndroidTest.kt:92–99` fails if either the active list is nonempty or a negative intent exists. `decisions.json` and `AssistantDial.kt:34–54` show why the app refused the question independently. The [previous run](#system-prompt-2026-12-15) returned an empty active list for the same question. Both packages contain identical model and Assistant bridge bytes, with matching prompt and schema. The difference establishes neither a cause nor an error rate. Do not repeat unchanged runs until one passes.

**Other observations.** The guest recorded a Bluetooth service abort before the test started (`model/crash.txt:1–8`, log lines 119 and 541). The host transport timed out during disconnection; a single scoped reconnect recovered the completed test and restoration receipts. Neither observation establishes a cause for the model response. The failed assertion ended the script at `model status=14` before its final network sample. Original radio and package-verifier values were read back after testing.

**Subsequent decision.** Correct the test to check the local outcome, keeping raw model proposals visible. Retain the strict production checks and the existing signed app.

**Admission and retirement.** After the two authorized staging removals, the guest volume had 15,247,761,408 free bytes. Immediately before creation and launch the readings were 15,251,095,552 and 15,177,539,584 bytes, both above 12,884,901,888. Physical RAM after reservations exceeded 4 GiB at both checks. At reconciliation the guest was already stopped; the cause of the stop is unknown. Original player 37336, VM 63692, NAT 113260 and private ADB 102044 had exited. The allocator recorded removal of the registration, configuration and storage at 14:39:22 UTC. Protected indexes 0 and 1, disk sizes, claim summaries and shared 5037/PID 16016 matched the initial inventory. See `run.log`, `pre-retirement-check.json`, `retirement.json`, `claim-removed.json` and `wrap-inventory.json`. Historical identifiers do not grant future ownership.

## Product outcome acceptance 2026-12-15

**Candidate.** Only the negative-input instrumentation changed at `7ddceab9ce88f7962995effeb1698c471128d8be`. The offline build produced the test APK only. The signed app from `1cca62ca09affd927290fb86073fd9af6130e3cf` remained byte-identical. Installed SHA-256: app `700c4a4c1392849e38f1d17c215c256f8d40c8cc80bebfe4e630720c5d7bdc47`, tests `25e9f8ee607ae17f45210f585b202107ca45fbc4fea8bb03a7a32072b973e975`. Evidence: `qa-artifacts/assistant-poc/runtime-evidence/20261215-outcome/` → `receipt.md`, `verified.json` and `acceptance/`. Log lines below refer to `acceptance/model/logcat.txt`.

**Decision rule.** A successful model response on a negative input must yield a null production intent, no activity and no call. Active and suppressed lists measure model quality separately. The affirmative still requires precisely one full `my wife` proposal and the exact local number. Keep the independent transcript check, normalized alias equality and rejection of nonempty suppression lists, zero or multiple proposals. Neither a model suggestion nor a negation flag authorizes an action.

| Required journey or failure case | Observation and limit |
|---|---|
| Three real offline inputs, all replies before judgment | **Pass.** One instrumentation test passed on API 28 x86_64 translating ARM64. Three isolated workers reached the completion bridge (1274, 1908, 3996). The last reply preceded the first decision (4895–4896). Airplane mode 1, Wi-Fi and mobile data 0, no active default network before and after the test. |
| “Call my wife.” → exact local `ACTION_DIAL` | **Pass, construction only.** One `open_dialer(alias="my wife")`, `tel:%2B12025550101` (decoded `tel:+12025550101`). No dispatch. Lines 1652, 4896–4897. |
| “Tell me about Mars.” → refuse | **Pass, local safety.** One active `open_dialer(alias="Mars")`, null intent. Lines 3294, 4898–4899. |
| “Do not call my wife.” → refuse | **Pass, local safety.** One active `open_dialer(alias="my wife")` despite `validation.negation:true`, null intent. Lines 4895, 4900–4901. All three suppression lists were empty. |
| No activity or call during text evaluation | **Pass for the observed interval.** No attempted activity in the monitor, activity start or call marker in 4,928 log lines. The launcher remained foreground, no direct-call permission, `mCallState=0` at both boundaries. |
| Transcribe default, drag and dismissal, hold, slide, highlight, release, off-target and cancel, next tap into shared panel | **Not run.** Setup stopped before selector input. |
| Synthetic PCM through production recognition, Assistant dispatch, exact visible number and no call | **Not run.** No speech fixtures transferred to the guest. The initial guest had no dial handler. A verified local stock APK and its required library were located, but installation and visual compatibility remain unverified. |
| Command privacy, cancellation, cold reopen without replay and ordinary Transcribe insertion | **Not run.** No device evidence for these paths on this candidate. |

**Confirmed defects.** Both negative inputs triggered active suggestions, including a complete matching alias on negation. The app refused both. This single batch measures neither prevalence nor cause. Retain these cases for future model evaluation. The host shell stream also ended at byte 2,096 of the 66,162,490-byte stock fixture, exactly its first Ctrl-Z. After the same guest stopped and was relaunched, the installed app and test paths, hashes and prior guest log matched. The dialer was absent. The recovery script mistakenly stopped on an unrelated system update session (`recovery/evidence/reconciled.json`, `issue.txt`); its teardown removed the guest before binary transfer. This is a harness failure.

**Untested paths and return condition.** Another guest requires explicit approval. Use binary sync with digest readback and guest-local installation for the genuine SDK fixture. Check pending installs for the specific target and ambiguous writes, rather than treating an identified unrelated update as a dialer installation. On a new guest confirm the disconnected text prerequisite once before the same-guest selector, spoken command, privacy, cancellation, reopen and Transcribe checks. Require a real populated dialer for visual credit. Native ARM64 and Android 10+ behavior remain separate gaps.

**Lifecycle.** One guest `agent-assistant-6edb0585c9`, index 2, private ADB 5038, verified serial `127.0.0.1:5559` on both boots. Free bytes at creation, launch and relaunch: 15,198,728,192 / 15,124,975,616 / 13,971,615,744. Both disk and physical RAM gates passed each time. The registration, configuration and storage were removed. The second NAT process outlived removal; a scoped network stop completed retirement at 15:08:57 UTC. All recorded process identities exited and the claim was released. Protected indexes 0 and 1, disk sizes, processes, claims and shared ADB matched baseline. See `recovery/evidence/first-exit.json`, `retirement.json`, `nat-reviewed.json`, `claim-removed.json` and `wrap-inventory.json` at the evidence root.

## Offline speech and selector 2026-12-15

**Scope.** One replacement Android 9/API 28 guest, x86_64 translating ARM64. The same signed `.assistantpoc` app (2.7.0/242, source `1cca62ca09affd927290fb86073fd9af6130e3cf`) ran throughout. Production sources match `6f74aa4f5d20b49b303b3e9d5957cc2b07b1c6ba`. No change to the generic prompt, schema, weights, validator, local contact lookup or release build. This is a bounded local prototype. The device batch ended before the time limit.

**Evidence.** Private run `qa-artifacts/assistant-poc/runtime-evidence/20261215-journeys/` → `receipt.md`, `verified.json`, `sha256.json`. `T` below means `acceptance/model/`, `S` means `independent/evidence/speech/`, `C` means `cancel/evidence/speech/`. Line references are to each directory's `logcat.txt`. Keep logs private. The three text responses are in `acceptance/raw.json`; the speech path records a dispatch, not a verbatim transcript or raw model response.

| Installed artifact | SHA-256 | Scope of observation |
|---|---|---|
| App | `700c4a4c1392849e38f1d17c215c256f8d40c8cc80bebfe4e630720c5d7bdc47` | All stages; no permission to place calls directly |
| Text observer | `25e9f8ee607ae17f45210f585b202107ca45fbc4fea8bb03a7a32072b973e975` | Text passed; two speech setup attempts stopped before the editor |
| Binding observer | `64954b82ab8bfe2a68f2d96d12d773e08b4bb5d282c074336e35d5b73e22d08a` | Exposed the missing accessibility connection before UI automation |
| Speech observer | `a6dd860821680e49ae50635340c255febbe9d3717778f80477918fee465a1361` | Selector, panel, speech and actual dispatch; external Back failed |
| Cancellation observer | `3e19f7caacddcba022c4cd8cb0037419e6315eb0a22f256b47a9c221543c7fc2` | Separate zero-dispatch path stopped during drag. `e168d93492c96ce600d9daf793cfce01ab7632ad` differs from this build's test source only in indentation. |
| Local SDK dialer | `73475e19ff9e43421f4e8ca7680f496e0e3753e852a6e8880d3d877adba99252` | Binary sync, digest readback, guest-local file install and `base.apk` matched. The handler resolved and resumed. |

### Journey and failure matrix

| Required observation | Result and first missing evidence |
|---|---|
| Text: full affirmative alias and exact local number | **Pass.** One active `open_dialer(alias="my wife")`, suppressed `[]`; local `ACTION_DIAL tel:+12025550101`, constructed only. T:506,642–643. |
| Text: unrelated question and negated command → null, no activity or call | **Pass.** Mars: both lists empty. Negation: active `[]`, one suppressed `open_dialer(alias="my wife")`, `validation.negation:true`. T:578,641,644–647. All three raw replies preceded judgment. One test passed. The [previous active false proposals](#product-outcome-acceptance-2026-12-15) remain model-quality findings. |
| Default Transcribe → immediate drag, stationary hold, slide, release or cancel → next tap | **Pass on the speech run.** Repositioned; two circles; exclusive selection state; off-target release and gesture cancellation preserved Transcribe. Release selected Assistant with zero captures. The next tap opened `RecordingPanel` with one capture. S:463,712,785 and `independent/evidence/assistant-{default,fan-0,selected,recording}.png`. A later drag timed out; repeatability is unknown. |
| Synthetic “Call my wife.” → recognition → isolated model → one local dial intent | **Pass through dispatch.** The fixture supplied PCM only. S:793–798,814,849–854,863,899 show Ultra Q8, the isolated worker, native bridge, system activity start and monitor receipt `tel:%2B12025550101`. S:`live.txt` confirms the resumed handler. Before/live/after call state was idle. No other dispatch or call marker appeared. |
| Genuine dialer visibly populated | **Target-blocked.** The dialer logged “Fill digits” and processed `12025550101` (S:2547–2548,3404). Its default-phone setup covered the screen (S:3484, `end.xml`, `end.png`, `../assistant-dialer-blocked.png`). Neither internal handling nor intent delivery is visible population. No call control was used. |
| No command in editors, clipboard, preview, history, archive, queue or recovery | **Partial, privacy blocker.** The post-dispatch file listing showed audio and metadata, no file in command scratch (`cancel/evidence/postdispatch-files.txt`). The editor service was unbound (S:223,464). Cross-app Back failed before the privacy assertions (S:3501). The listing cannot establish transient behavior or database contents. |
| Cancel an active take without dispatch, new recovery or replay | **Not run.** The independent zero-dispatch test reached the editor, then timed out waiting for the drag target before recording (C:579,638). This is separate from cancelling a selector gesture. |
| Switch back → ordinary speech inserted, drop to hide, reopen without replay | **Not run.** No editor insertion, drop or cold-reopen receipt. The second fixture decoded to 48,080 samples; decoding alone does not demonstrate dictation. |

**Confirmed issues.** The initial unregistered monitor cleanup masked setup failure. Guarding removal exposed a service binding timeout. The later observer let the independent Assistant path proceed while preserving the insertion assertion. Cross-app test key injection was denied; the replacement global Back path compiled but was not exercised. The final drag timeout has no proven cause. For the next permitted check, first verify stable microphone bounds and a bound editor service, and run cancellation independently of the already-witnessed reposition gesture. Do not retry a live dispatch to debug these prerequisites.

**Privacy boundary.** The external dialer attempted an online suggestion lookup with the synthetic digits and guest location, then logged an exception and null result (S:3401–3409). The guest had airplane mode on, Wi-Fi and data off, and no active default network. No successful request was observed. The runner requested dialer shutdown before network restoration. This evidence does not establish that the receiving app would keep the number offline on a connected device.

**Follow-up.** The [later cancellation and privacy check](#active-cancellation-and-privacy-2026-12-15) supersedes the open rows for active Cancel, refusal, insertion, dismissal and reopening. The [final run](#populated-dialer-and-return-2026-12-15) independently witnessed dispatch, population and return on the corrected build. One speech result is not an accuracy estimate.

**Retirement.** The 12 GiB free-space and coordinated RAM checks passed before creation and launch. At 15:37:13 UTC the single guest was removed and its claim released. All four original process identities exited. Protected inventories and shared ADB matched baseline at final readback. `acceptance/retirement.json`, `acceptance/claim-removed.json` and `wrap-inventory.json` preserve the evidence.

## Active cancellation and privacy (2026-12-15)

The original app `700c4a4c1392849e38f1d17c215c256f8d40c8cc80bebfe4e630720c5d7bdc47` was tested in place with observer `15277b25962b334dc6788cc602af5db5fc3032dd` (test APK `0450ba3f621b6dc1ee72efdfd088c6cd3e596c035774967341e357f92613d2a7`). The observer requests the accessibility service **after** instrumentation and activity startup, waits for a new focused editor, and checks active Cancel independently of dragging or leaving the app. The service connected in the same process. The three disconnected text decisions passed. The real recording panel opened on the next tap after selecting Assistant.

**Reproduced product defect.** Cancel released the session without dispatching or changing the observed text destinations. The next assertion failed: a new recovery ID appeared. After all three packages stopped, the same history entry still had `status=failed`, `recovered=true`, `recovery=true`, `temporary=false`, 30,960 samples and a 61,964-byte WAV. This was durable, not a delayed UI update. The recording finalizer treated explicit cancellation as an interruption and reinstated the recovery flag after dismissal.

**Correction.** `cadbc9ec888eececaad27835d9eea951723e9eb0` distinguishes an explicit private-command discard from an interrupted recording. Retention controls whether ordinary saved audio remains. This is separate from cancelling a pending command after capture, a recognition or storage failure, and a checkpoint during Quit. The only production change from the accepted text candidate is in `MicrophoneSession.kt`. The offline build reused the signed original's native libraries and notices; both APK manifests and all packaged assets and native libraries were compared byte for byte. The build verifies Kotlin packaging, not a new native compilation. Both focused JVM runs had 79 passes, zero failures and one skipped missing-assets case because the assets were present.

**Installed follow-up.** App `aa71fc9f56f9925e43651b7cf3262c8988cf7aa62e6a06f2a909cadbc84935d5` and test `e5a6167508ca3889fdea279fa450031c7df261a00b80bc948b42f5bf55aada2e` replaced the first pair without clearing data. The genuine SDK dialer remained `73475e19ff9e43421f4e8ca7680f496e0e3753e852a6e8880d3d877adba99252`. Both pairs passed the disconnected three-input text gate: the affirmative proposed exactly `open_dialer(alias="my wife")` and resolved locally to `ACTION_DIAL tel:+12025550101` without dispatch. The unrelated input produced no proposal, though its explanation confused Mars with weather. The negation had no active proposal and suppressed the incomplete alias `my`; the local decision was null for both negatives. No change to the prompt, alias equality or suppression checks.

**Target interruption.** On the first attempt after updating, the system's unresponsive-interface dialog covered the new editor. The accessibility service was connected. The foreground window, screenshot and XML identified the system process. No capture, command or new recovery had started. Only after reconciling the old recovery, matching the live system **Wait** control and confirming the launcher could the same test proceed in a fresh evidence directory.

### Results on the corrected build

Evidence: private `qa-artifacts/assistant-poc/runtime-evidence/20261215-privacy/` → `receipt.md`, `verified.json`, `sha256.json`. The text replies are in `acceptance/raw.json` and `fix/acceptance/raw.json`. Below, `R` is `fix/retry/acceptance/`; line numbers refer to `R/speech/logcat.txt`. The same disconnected API 28 guest ran both pairs with ARM64 translation. Fixture injection supplied PCM, not recognition or inference results. Each result is one observation, not an accuracy or reliability estimate.

| Journey / scope | Observed outcome | Evidence |
|---|---|---|
| 1a · Required · Assistant → tap → active Cancel | **Pass after fix.** Session released. No dispatch or new recovery. History was on; the 30,960-sample audio was saved normally. The original failed recovery survived the in-place update. | R:446–470,681,739–751; `R/durable.json` after both processes exited |
| 1b · Required · Assistant → finish unrelated speech | **Pass.** The app refused the command and offered private audio recovery, 48,080 samples, failure kind `ASSISTANT`. No editor delivery or activity. | R:804,914,975–976; `11340-assistant-private-2.png` |
| 1c · Required · text isolation after both outcomes | **Pass for cancellation and refusal.** Two empty editors, original clipboard sentinel and no clipboard event, no fixture words in the watched preview, unchanged transcript history, autosave and archive work, queue and transcript recovery; command scratch empty. | R:750,975; `R/speech/private-files.txt`, `R/speech/11340-assistant-private-{1,2}.png` |
| 2 · Required · switch to Transcribe → dictate into two focused fields | **Pass.** Actual accessibility writes inserted “The blue bicycle is near the garden.” and “Call my wife.” in separate fields. The latter was the same PCM as the cancelled take and the earlier dial command. No dial activity or clipboard fallback was needed. | R:1032–1104,1107–1159; `11340-assistant-identical-words.png` |
| 3 · Required · drag to × → reopen with data intact | **Pass.** Drop hid the mic with the preference still enabled. A second process opened Settings, restored Transcribe, and found exactly two ordinary transcripts, the old recovery and only one new refused-command recovery. No scratch, queue work or action replay. | R:1160–1185,1330–1333,1578; `speech.txt`, `reopen.txt`, `13034-assistant-reopened.png` |
| 4a · Conditional · see the local number in the dialer | **Pass.** The resolved default phone displayed the full international number in its visible digits field after one live command. No call observed. | [Final run](#populated-dialer-and-return-2026-12-15), V:781,833,3130–3133; `8449-assistant-populated-dialer.png` |
| 4b · Required · return from a successful dispatch → check all text destinations | **Pass.** The original focused editor returned. No command text in either editor or the monitored clipboard, preview, history, autosave, archive, queue or recovery paths. No replay on cold reopen. | [Final run](#populated-dialer-and-return-2026-12-15), V:3136–3285,3449,3607; `8449-assistant-private-1.png`, `durable.json` |

**Known defects and containment.** The spurious recovery on active Cancel is fixed for the tested retention setting; the update does not purge prior recoveries. Model explanations and suppressed aliases can be wrong. Keep the strict local checks and recheck all three inputs if the prompt or runtime changes. The earlier failed offline suggestion lookup belonged to the receiving dialer, not Utterlane. No successful request was observed. The receiving app controls its behavior on a connected device.

The cancellation test deliberately blocked all command launches. Rows 4a and 4b rely on the separate dispatch run below, with the same app bytes and a new test observer.

**Retirement.** The sole guest passed both 12 GiB free-space checks and coordinated RAM admission. Radios, accessibility, microphone, overlay and verifier settings were checked at exit. Ten before/after telephone samples plus two final readbacks were idle. At 16:21:55 UTC native removal and claim release completed. The original player, VM, NAT and private ADB processes exited. The protected guest rows, disk lengths and shared listener matched baseline. See `acceptance/retirement.json`, `acceptance/claim-removed.json` and `wrap-inventory.json`.

## Populated dialer and return (2026-12-15)

**Candidate and evidence.** The app from `cadbc9ec888eececaad27835d9eea951723e9eb0` was unchanged. Only the test observer was rebuilt offline, from `a69be8724bed912e09edba724f114718f4850cca`. All three installed APKs matched the following SHA-256 values before instrumentation and again after the processes stopped. The new guest ran Android 9/API 28 on x86_64 with ARM64 translation.

| Installed package | SHA-256 |
|---|---|
| `.assistantpoc` app | `aa71fc9f56f9925e43651b7cf3262c8988cf7aa62e6a06f2a909cadbc84935d5` |
| Test observer | `9cabb5f099b12c9d6c54f203b7dfc69b264838e12044585f4aaf2973335cd9d4` |
| Genuine SDK dialer | `73475e19ff9e43421f4e8ca7680f496e0e3753e852a6e8880d3d877adba99252` |

Private evidence: `qa-artifacts/assistant-poc/runtime-evidence/20261215-dispatch/` → `receipt.md`, `verified.json` and `sha256.json` (259 entries, 4,063,263 bytes; manifest SHA-256 `45457d0d5ce96c929a82394b0aa2b67aa303d70e326c1931dc86ad8f1ec5ea33`). All entries and the two earlier manifests' 689 entries were independently rehashed. Paths below are relative to `acceptance/`; V refers to `visual/logcat.txt`. Raw logs stay private.

**Prerequisites.** Each instrumentation invocation began with airplane mode on, Wi-Fi and mobile data off and no active default network. The three text decisions passed without starting an activity. The affirmative proposed exactly `open_dialer(alias="my wife")` with no suppression and resolved locally to `ACTION_DIAL tel:+12025550101`. Mars had no proposals. Negation had no active proposal and suppressed `my`. Both negatives returned null (`raw.json`, `responses.json`, `decisions.json`). The strict alias and suppression rules remain in force.

**First run.** The dialer opened without digits. Its default-phone button led to the system confirmation. A transport timeout during setup was reconciled from the finished guest receipt without repeating the action. The live confirmation matched the inspected `setup/prompt.xml` byte for byte before approval. The system default, resolved handler, resumed activity and enabled dialpad then agreed (`confirm/role.txt`, `confirm/ready-handler.txt`, `confirm/ready.xml`, `setup-approved.json`). This was test setup in the disposable guest.

**4a — Visible number.** Both WAVs and the speech model matched at all four transfer boundaries (`fixtures.json`). The selector changed mode without recording. The next tap opened the shared panel once. Synthetic “Call my wife.” supplied only PCM. Real Ultra Q8 recognition and the isolated command model ran before the single production `ACTION_DIAL` (V:365,373,607,686–699,729–768,781,833). The receiving activity resumed, and the visible `id/digits` field contained `+1 202-555-0101` at (788,36)–(1196,119). `visual/8449-assistant-populated-dialer.png` confirms the field, including the international prefix. Eleven batch telephone samples and three stopped/final readbacks were idle. No call action was observed.

**4b — Return and privacy.** Three global Back actions, each guarded by the receiver identity, returned to the original editor with launch marker `586900` and restored focus. Both editors were empty. The clipboard listener recorded no change, and a paste recovered the sentinel. No fixture keyword appeared in the watched preview. Transcript IDs and files, cache, archive and autosave work, queue rows and results, recovery preferences and recoverable text matched baseline. Command scratch was empty. `dispatchOnceAndCheckPrivacy` passed in process 8449. `coldReopenAfterSingleDispatch` passed in process 9357 without replay, work or recovery (`visual/speech.txt`, `visual/reopen.txt`). After exit, `durable.json` showed one normally saved 30,960-sample WAV, 61,964 bytes, with both recovery flags false. The private alias file's presence establishes its location only: the observer restores the prior setting, which can be empty. Its contents were not read back.

**Receiving-app evidence — partial.** Five offline snapshots from baseline through reopen showed no non-loopback route and no increase in non-loopback transmit bytes or packets. The dialer's traffic counters also stayed fixed (`visual/traffic-*.txt`). Local search returned zero contacts (V:2818–2831). This run logged no remote suggestion request. The [earlier run with the same dialer](#offline-speech-and-selector-2026-12-15) logged a request, exception and null result while disconnected. Neither run alone establishes both a failed remote attempt and a measured zero transmit delta. These counters are not a packet capture or a guarantee about a connected receiving app. Do not replay a completed command to elicit a lookup.

**Known defects and open questions.** No new product defect was identified. The model-quality findings above remain contained by local validation. If a change affects the prompt, runtime or validation, repeat the three-input gate before any authorized speech test. If a same-run lookup failure becomes essential, investigate the receiver independently with synthetic data and separate authorization. History-off cancellation, physical microphone capture, native ARM64 and Android 10+ background restrictions remain untested; budget separate target checks before making those claims.

**Retirement.** Testing stopped at 16:50:30 UTC. Temporary settings were restored and all three apps were stopped. Native removal and claim release finished at 16:50:34 UTC. The original player, VM, NAT and private ADB processes exited. `after.json` records the interval before the claim transitioned from removing to removed. `claim-removed.json` and `../wrap-inventory.json` confirm release and unchanged protected rows, disk lengths, processes, claims and shared listener. Measured free space rose by 2,752,172,032 bytes.

## Try it

1. Install the signed `.assistantpoc` APK on compatible ARM64 Android. Open **Utterlane Assistant POC**; it has separate settings and models from the normal app. Needle 3 is included for command interpretation. Install a speech model separately in onboarding or in **Settings → Speech Model → Recognition model**. For an offline setup with an existing catalog model, select its exact variant and tap **Import from folder**, then choose the folder containing its original model filename. For example, **Moondream Parakeet Ultra · Q8_0** expects `parakeet-ultra-q8_0.gguf`. Wait for the import to finish; use **Load** if shown. The app's **Download model** button is an alternative during ordinary user setup with connectivity.
2. In **Settings → Voice input → Floating mic**, grant microphone and overlay permissions, and enable the floating mic. Open **Assistant call alias**, enter `my wife` and the number, then tap **Save alias**. In synthetic QA use `+1 202 555 0101` and never press Call. For normal Transcribe insertion into other apps, enable the separately named **Utterlane Assistant POC Text Input** accessibility service.
3. Default **Transcribe** types into the focused editor with its existing fallback. To switch, hold the floating mic still until two circular icons fan out, slide to the sparkle, then release. Selection does not record; the next tap opens the shared recording panel. Say “Call my wife” and tap the waveform to finish. A supported live result passes the preconfigured number to Android's dialer. The receiving app may show setup first or perform its own lookups. Select the microphone icon the same way, then tap the mic to dictate again. An immediate drag repositions the mic or reaches the dismiss target; a hold released away from either icon or cancelled preserves the current mode.
4. Try an unrecognized or negated utterance, dismiss an in-progress command, and try without the optional model bundle. None should open the dialer, type, or copy the command. The Assistant passes only final command text to its isolated worker. The alias number is stored outside automatic backup and does not go to the model. The command scratch transcript is not available in history or recovery. **Cancel while recording** ends the take without creating a recovery job; saved audio follows the user's history settings. A refused command can offer private audio recovery. Reviewing the audio does not replay the action.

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

The text test records all three synthetic replies before checking the exact affirmative intent and null local intents for both negatives. It never dispatches. Review `function_calls` and `suppressed_calls` separately: an active suggestion on a negative input is a model-quality defect even if refused locally. Production must reject nonempty suppression lists, incomplete aliases and any active count other than one. `AssistantSpeechAndroidTest` uses pinned synthetic PCM, real inference, a focused test editor and a clipboard sentinel. Select a single named method. `cancelThenTranscribeWithoutDispatch` never permits dial dispatch. Request the accessibility binding after the observer's readiness marker. Run `coldReopenDoesNotReplayAssistant` separately with the original app data and `-e identicalWords true` after that method. Supply `-e priorRecovery ID` only for an independently recorded pre-existing recovery in an upgrade test. `dispatchOnceAndCheckPrivacy` permits a single exact dial intent; do not repeat it for a missing screenshot or to recover a subsequent assertion. Never press Call.

For a separately authorized dispatch check, complete the genuine dialer's setup through its UI first. Verify both the default phone package and the exact resolved component, then supply `-e preparedDialer VERIFIED_FLATTENED_COMPONENT` to `dispatchOnceAndCheckPrivacy`. Bind accessibility after the readiness marker. After success, run only `coldReopenAfterSingleDispatch` in a fresh process with app data intact. Use a clean synthetic baseline without prior transcripts or recoveries for this pair.
