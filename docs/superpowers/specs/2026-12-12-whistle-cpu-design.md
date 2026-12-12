# CPU-only Whistle speech recognition

Approved scope: add the original seven-language Whistle model as an opt-in built-in Speech Model. Its default 16,919,407-byte `whistle.cact` is pinned to model revision `88cb00eeb8928ddbcd410b491584f938ba030b07` and SHA-256 `b6e02f048568ac5d01a2042556c658061e699acbc0aa2a1439f52f3d461dffeb`. Existing model defaults, shared dictation UI and entry points remain in place.

## Runtime and build

The existing CrispASR dispatch cannot load Whistle architecture or weights. A prebuilt archive is a poor fit for Utterlane's source-build distribution. Use only the portable C99 inference sources from [whistle-esp32](https://github.com/andrisgauracs/whistle-esp32/tree/383e0088d7140a89a9111aa985671190a9048aa3), compile them with the current Android NDK into a separate JNI library, and retain source provenance, Apache-2.0 notices, and a record of Utterlane modifications. The model stays separate from the APK. No Python, embedded service, remote account, telemetry, executable acquisition, or accelerator is involved in inference. Existing supported APK ABIs define the build targets.

## Setup and lifecycle

Use the existing built-in model picker, private catalog storage, explicit download or folder import, checksum verification, and `:recognition` worker. The worker loads Whistle's native library only for a request using Whistle, and its normal watchdog, reset and idle policies remain in force. A saved file or queue job can request its recorded model without changing the app-wide preference; a new task still uses the model chosen in Settings. An already-running session keeps its model and recovery state.

## Speech and recovery

The worker receives bounded 16 kHz mono PCM. Whistle receives the owned, non-overlapping span of each existing audio window because it does not supply reliable word times. It reports text in English, German, French, Spanish, Italian, Dutch or Polish with language detected by segment. Translation, within-segment language switching, word timing and automatic speaker alignment are outside this backend's initial capability. Unsupported automatic speaker labeling continues as plain transcription, without overwriting the user's preference.

Only a completed decode, or an explicitly recognized silent window, may commit a segment. Preserve valid earlier segments and the original audio under the existing retention and recovery path. Remove the portable port's speech-rate heuristic from this path, retain the model's real context limit and loop guard, and keep the stop reason through the native boundary. On a limit or loop, a bounded retry may split at a clear quiet boundary; it publishes neither half unless both complete. Without a safe cut or if either retry fails, report the failure through existing recovery so the user can retry or choose another model. A failed native load or decode must not stop microphone capture.

## Acceptance

One real setup-and-transcribe journey with the exact model and a representative failure preserving recoverable source audio. Check an accented second language, a final distinctive tail, and a recording exceeding 30 seconds; confirm ordinary speech ends cleanly, offline inference, and switching to another model. Check native compilation, package alignment, and source-scan inputs. This is a local feature delivery; publication and any comparative speed or accuracy claim are separate.
