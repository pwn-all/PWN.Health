# ONNX Runtime for this app

The app runs ONNX Runtime 1.32.0 as `app/libs/onnxruntime-android-1.32.0-pwnall.aar`, built from
source by `build.sh` in this folder, not the AAR Microsoft publishes on Maven Central. Two reasons:

- **Telemetry.** From 1.29 the official AAR compiles in Microsoft's 1DS telemetry client: native
  code that posts device and model details to `mobile.events.data.microsoft.com`, a
  `TelemetryInitializer` provider that starts it at every launch, and the `INTERNET` and
  `ACCESS_NETWORK_STATE` permissions it needs. A manifest rule can only switch the start off; a
  build with `--no_telemetry` has nothing to switch. `build.sh` refuses an AAR that carries the
  collector, a permission or a provider before it writes one, and `OnnxRuntimeBuildTest` reads the
  AAR again wherever the unit tests run.
- **Size.** The official AAR carries every operator and three accelerators the app never uses
  (NNAPI, XNNPACK, WebGPU). This build keeps only the operators `ops.config` names.

| `libonnxruntime.so` | Maven 1.32.0 | this build |
|---|---|---|
| arm64-v8a | 36,307,784 B | 15,575,784 B |
| armeabi-v7a | 25,791,836 B | 10,113,768 B |

The AAR is not committed: `app/libs/*.aar` is git-ignored, and every machine that builds the app
runs `build.sh` first — a developer once per clone, CI in the `onnxruntime` job of
`.github/workflows/build.yml`, which keeps the AAR in GitHub's cache under the hash of every file
the script reads, and F-Droid in its recipe (docs/FDROID.md). Until the AAR is there, a build that
compiles stops at `checkOnnxRuntimeAar` in `app/build.gradle.kts` with a message naming the script.
The script reads `ops.config`, `settings.json` and `neutral_paths.py` beside it; after a change to
any of them, or to the script, run it again.

## Adding a model

A model that needs an operator this build left out fails on the phone at session creation with
"Failed to find kernel" — and only there: the JVM tests load the full desktop runtime from Maven.
So, before shipping a new `.onnx`:

1. Put it, with every other `.onnx` the app runs — `find app/src/main/assets -name '*.onnx'` lists
   them: `ocr/PP-OCRv6_small_det.onnx`, `ocr/PP-OCRv6_small_rec.onnx`,
   `ocr/eslav_PP-OCRv5_mobile_rec.onnx`, `photo_v3.onnx` and `chat/reader.onnx` — in one folder, and run
   `ORT_DISABLE_TELEMETRY=1 python3.12 make_ops_config.py <onnxruntime checkout> <folder>` (it needs
   `onnxruntime==1.32.0`, `onnx` and `flatbuffers`). The config is the operators of the raw graphs,
   plus those of the same graphs after ORT's own level-"all" optimisation for ARM — the fused
   `com.microsoft` kernels the phone actually runs — plus the same operator families at opsets
   11–18 as headroom. The committed config is made so from all five files. The JVM test
   `OnnxOpsConfigTest` holds every `.onnx` under the assets to both halves of this step: its raw
   operators are in `ops.config` at its opset, and the list above names it.
2. If `ops.config` changed, commit it with the table below. Run `build.sh` again before building;
   CI builds the AAR again by itself, since the config is part of its cache key.
3. Run the instrumented tests on a device or emulator — `LabDocumentReaderTest` creates every OCR
   session through this runtime, `ShippedModelsTest` the chat reader's and the food network's —
   and a release build on a phone (R8 can break ONNX Runtime's JNI lookups, which find Java types
   by name; `verifyPlayReleaseKeeps` and `verifySideloadReleaseKeeps` guard the keep rule for them).

## What is built

| | |
|---|---|
| release | the tag `v1.32.0`, commit `fab30a46491a40f5e4c968b80e8a59acbbb91b53` |
| `ops.config` | SHA-256 `60f69ba7a876899361a1ff11374a7471ac17bb4a99e5a30d83f83c2560318fde` |

`build.sh` pins the commit with all forty digits: it refuses a `v1.32.0` that is some other commit,
and prints the id it built from. The AAR's own libraries name seven of them (`strings
libonnxruntime.so | grep git-commit-id`), and `OnnxRuntimeBuildTest` holds the AAR to those.

Two builds of the same inputs are not the same file byte for byte. A build on Linux and one on a Mac
have had the same entries, the same `classes.jar`, and libraries with the same exported symbols,
needed libraries and 16 KB alignment, within 184 bytes of each other's size; but the code and
constants inside `libonnxruntime.so` lay in another order, and each names the NDK's clang as built
for its own host. So the AAR is held to its inputs and to what it must and must not contain, not to
a checksum.

The libraries compile in the path of every source file, for their error messages, and so the
directory they were built in. `neutral_paths.py`, which `build.sh` runs on the AAR it copies,
replaces that directory with `/ortbuild/` padded with `./` to the same length: no offset in a
library moves, and the paths still name the same files of the source tree.

`ops.config` stays byte for byte the file `make_ops_config.py` wrote: the table above names it by
its SHA-256, and with a changed comment it would be another file. Its header names the models it
was made from, which the script writes from the files it is given.

`build.sh` takes what it downloads by what it is: the JDK archive by its SHA-256, cmake, ninja and
flatbuffers as one release each with the wheel's SHA-256, ONNX Runtime's dependencies by the SHA-1
`deps.txt` pins, and ONNX Runtime by that commit. `aapt2` comes from Google's Maven repository
through Gradle, which checks no figure written here.

## Raising the release

The release is one on every side, and `OnnxRuntimeBuildTest` fails until all agree:

1. `ORT_TAG` in `build.sh`, and `ORT_COMMIT` the commit that tag is, all forty digits of it
   (`git ls-remote https://github.com/microsoft/onnxruntime.git refs/tags/<tag>`).
2. `ops.config` made again from all the models with `onnxruntime==<the release>` (step 1 of
   "Adding a model"), and its SHA-256 in the table above.
3. The AAR's name and the same version of `com.microsoft.onnxruntime:onnxruntime` in
   `app/build.gradle.kts`, with that artifact's hash in `gradle/verification-metadata.xml`
   (docs/BUILDING.md says how), and the release in this file's commands and table.
4. `build.sh`, which stops at once if a line it patches in ONNX Runtime's packaging scripts has
   changed, then `./gradlew check` and step 3 of "Adding a model": the instrumented tests on a device
   and a release build on a phone.

The script is written for two machines, a Mac with Apple silicon and Linux on x86_64, and `uname`
picks between them: each has its own JDK 17 archive and cmake and ninja wheels, by their SHA-256,
and its own SDK path for when `ANDROID_HOME` names none — `~/Library/Android/sdk` on the Mac,
`/opt/android-sdk` and then `~/Android/Sdk` on Linux. Another machine needs its own three files and
their hashes added beside them. On Linux the script needs a `python3` with `venv` and an ordinary
user: ONNX Runtime's `build.py` refuses to run as root. With three jobs in parallel it took 33
minutes there and about 3.3 GB under `WORK`; on a Mac, about an hour. How F-Droid runs it is in
[docs/FDROID.md](../../docs/FDROID.md).

## What `build.sh` works around

- `build_aar_package.py` forces vcpkg with Microsoft's internal asset cache; the script removes
  those two flags and the build takes its sources from `cmake/deps.txt`.
- Every dependency is fetched with curl into `mirror/`, which ORT reads first, each checked against
  the SHA-1 `deps.txt` pins, rather than by CMake's own downloader.
- `reduce_op_kernels.py`, which cuts the kernels down to `ops.config`, imports `flatbuffers`, and
  ORT's scripts install nothing; the packaging runs from the script's venv, which holds the
  flatbuffers release ORT's own schema is generated by.
- `--skip_tests` still compiles ORT's unit tests, and the reduced operator set leaves some of their
  constants unused, which `-Werror` refuses; `settings.json` turns the tests off.
- ORT's Java build runs AGP 7.4.2, whose `jlink` step fails under JDK 21; the script fetches a
  pinned Temurin 17. An outbound filter can keep that fresh binary off the network, so on a Mac with
  Android Studio `aapt2` is fetched into the shared Gradle cache first with Studio's JDK, and the
  Android packaging runs `assembleRelease` instead of `build` — the Java bindings' own tests and
  lint would each need more downloads.
