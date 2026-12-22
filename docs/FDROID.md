# Building PWN.Health for F-Droid

F-Droid builds every app it publishes from source, on its own build servers, from a recipe in its
[fdroiddata](https://gitlab.com/fdroid/fdroiddata) repository, and signs the result with its own
key. Two things about this app shape that build: the sideload build makes one APK per ABI, and
ONNX Runtime has to be built from source before Gradle runs. This page says how the build handles
both, what it needs installed, and gives a draft of the recipe. How the app is built and released
otherwise is in [BUILDING.md](BUILDING.md).

## One APK holding both architectures

```sh
./gradlew assembleSideloadRelease -Pfdroid
```

`-Pfdroid` turns the ABI split off and changes nothing else: the same `sideload` flavour, version
code, R8 shrinking and keep checks, and the same exclusion of the x86 libraries. The result is one
APK, `app/build/outputs/apk/sideload/release/app-sideload-release-unsigned.apk`, holding
`lib/arm64-v8a` and `lib/armeabi-v7a`; it is unsigned wherever `~/keys` is absent (BUILDING.md,
Signing), which on a build server it is. Without the property the same command still gives the two
per-ABI APKs the releases publish.

F-Droid's build takes exactly one APK from a recipe entry, under the version code the entry names,
and stops with "More than one resulting apks found" when the output folder holds two. F-Droid does
publish per-ABI APKs (arm64-v8a, armeabi-v7a and x86_64), but each would be a recipe entry of its own
with a version code of its own, since the repository tells one APK of an app from another by version
code; the universal APK needs one entry and the app's own version code. Neither way adds x86_64: the
app ships no Intel libraries.

## ONNX Runtime from source

F-Droid takes no binary from a source tree, and this one holds none: ONNX Runtime is not committed
anywhere. The recipe's `build` step runs `tools/onnxruntime-android/build.sh`, which writes
`app/libs/onnxruntime-android-1.32.0-pwnall.aar` (git-ignored), and Gradle runs after it; without
the AAR Gradle stops at `checkOnnxRuntimeAar` with a message naming the script. By hand:

```sh
WORK=/a/scratch/directory tools/onnxruntime-android/build.sh
./gradlew assembleSideloadRelease -Pfdroid
```

The script runs on a Mac with Apple silicon and on Linux x86_64, and `uname` picks which. On Linux
it needs git, curl, a `python3` with `venv` (`python3.12` is taken where there is one), the Android
SDK from `ANDROID_HOME` (else `/opt/android-sdk`, else `~/Android/Sdk`) and NDK 28.2.13676358 from
`ANDROID_NDK_HOME` or the SDK's `ndk/` folder, and an ordinary user: ONNX Runtime's `build.py`
refuses to run as root. It fetches the rest and checks each piece:

| What | Version | Checked by |
|---|---|---|
| Temurin JDK, for ONNX Runtime's own Java build (AGP 7.4.2) | 17.0.20.1+1 | the archive's SHA-256, as Adoptium publishes it |
| cmake, ninja, flatbuffers (Python wheels into a venv) | 3.31.10, 1.13.2, 23.5.26 | each wheel's SHA-256, as PyPI lists it |
| ONNX Runtime | tag `v1.32.0` | the full commit the tag has to be |
| ONNX Runtime's C++ dependencies | as its `cmake/deps.txt` names them | the SHA-1 `deps.txt` pins |
| Gradle and AGP, for ONNX Runtime's Java bindings | 8.7 and 7.4.2, as ONNX Runtime's `java/` names them | Gradle by the SHA-256 its wrapper names; AGP and what it fetches, by nothing written here |

The operators and the build flags, `--no_telemetry` among them, are in `ops.config` and
`settings.json` beside the script:
[tools/onnxruntime-android/README.md](../tools/onnxruntime-android/README.md) says what they are and
why. Before it writes the AAR, the script refuses one that carries Microsoft's telemetry collector,
a permission or a provider, so a build that runs no tests, F-Droid's among them, is held to that
as well. On Linux x86_64, with three jobs in parallel, it took 33 minutes and about
3.3 GB under `WORK`.

## Toolchain

What the app's build needs on the machine; the versions Dependabot raises are named by the file that
holds them, as in BUILDING.md.

| Tool | Version | Set in |
|---|---|---|
| JDK | 21 | not pinned (BUILDING.md, Toolchain) |
| Android SDK | `platforms;android-37.1`, `build-tools;37.0.0` | `app/build.gradle.kts` |
| Android NDK | 28.2.13676358, for the ONNX Runtime build only | `tools/onnxruntime-android/build.sh` |
| Gradle | the wrapper's | `gradle/wrapper/gradle-wrapper.properties` |
| Android Gradle Plugin, Kotlin, KSP | | `build.gradle.kts` |
| JDK 17, cmake, ninja, flatbuffers | above | `tools/onnxruntime-android/build.sh` |

## The recipe

A draft of `metadata/com.pwnall.health.yml` for fdroiddata. The version fields are placeholders for
the first release built this way: a `versionName`, a `versionCode` above every one already published,
and its tag. The `sudo` lines depend on what the build server's Debian release packages, and are
F-Droid's to settle.

```yaml
AntiFeatures:
  - NonFreeAssets
Categories:
  - Health Manager
  - Sports & Health
License: GPL-3.0-or-later
SourceCode: https://github.com/pwn-all/PWN.Health
IssueTracker: https://github.com/pwn-all/PWN.Health/issues
Changelog: https://github.com/pwn-all/PWN.Health/blob/HEAD/CHANGELOG.md

AutoName: PWN.Health

RepoType: git
Repo: https://github.com/pwn-all/PWN.Health.git

Builds:
  - versionName: X.Y.Z  # placeholder: the release's versionName
    versionCode: 0  # placeholder: the release's versionCode
    commit: vX.Y.Z  # placeholder: the release's tag
    subdir: app
    sudo:
      - apt-get update
      - apt-get install -y openjdk-21-jdk-headless python3-venv
      - update-java-alternatives -a
    gradle:
      - sideload
    build: ../tools/onnxruntime-android/build.sh
    ndk: 28.2.13676358
    gradleprops:
      - fdroid

AutoUpdateMode: Version
UpdateCheckMode: Tags
CurrentVersion: X.Y.Z  # placeholder
CurrentVersionCode: 0  # placeholder
```

The `build` commands run in `subdir`, after F-Droid's scanner has read the tree, with `ANDROID_HOME`
naming the build server's SDK and `ANDROID_NDK_HOME` the NDK `ndk` names. `UpdateCheckMode: Tags`
reads `versionName` and `versionCode` from `app/build.gradle.kts` at each new tag.

`NonFreeAssets` is there as a precaution. The models and data the app ships come from public
repositories and datasets, and the individual terms of each are not all recorded in this repository
(the README's Licence section names what is). The anti-feature can be dropped once each of them is
documented under a free licence.

F-Droid signs what it builds with its own key, so its APK and one from the Releases page cannot
update each other. F-Droid can instead ship the developer-signed APK when its own build of the same
tag comes out identical (`Binaries:` and `AllowedAPKSigningKeys:` in the recipe); that takes a
released APK built with `-Pfdroid`, which the releases do not publish today.

## The store listing

What F-Droid shows for the app is in `fastlane/metadata/android/`, in English, Russian and
Simplified Chinese, from the README of each language: `title.txt`, `short_description.txt` (at most
80 characters), `full_description.txt` and `images/icon.png`. Each release adds
`changelogs/<versionCode>.txt` in each language, at most 500 characters, from its `CHANGELOG.md`
section.
