#!/usr/bin/env bash
# Rebuilds app/libs/onnxruntime-android-<version>-pwnall.aar: ONNX Runtime for arm64-v8a and
# armeabi-v7a without telemetry, NNAPI, XNNPACK or WebGPU, and with only the operators ops.config
# names. README.md beside this script says why and how to check the result. The AAR is not
# committed and the app's build stops without it, so a clone runs this once before its first build,
# and again whenever this script, ops.config or settings.json change.
#
#   tools/onnxruntime-android/build.sh            # about an hour on an M-series Mac
#   WORK=/some/dir tools/onnxruntime-android/build.sh
#
# Needs: git, curl, python3.12 (or another python3 with venv), the Android SDK and NDK 28 or newer
# (NDK 28 aligns ELF segments to 16 KB, which Google Play requires). A JDK 17 is fetched into $WORK:
# ORT's own Java build runs AGP 7.4.2, whose jlink step fails under Android Studio's JDK 21. Runs on
# a Mac with Apple silicon and on Linux x86_64, the two machines the JDK and the cmake and ninja
# wheels below are pinned for; `uname` picks the set, and the SDK path taken when nothing names one.
#
# What it downloads it takes by what it is: the JDK archive by SHA-256, cmake, ninja and flatbuffers
# one release each with the wheel's SHA-256, ORT's dependencies by the SHA-1 its deps.txt pins, and
# ORT itself by the commit its tag has to be.
set -euo pipefail

ORT_TAG="${ORT_TAG:-v1.32.0}"
# The commit that tag is, all forty digits of it: the build-info string of the libraries
# ("git-commit-id=" and seven digits) keeps only seven, which tell a moved tag from one that was not
# but would not stop a commit made to begin with them.
ORT_COMMIT="${ORT_COMMIT:-fab30a46491a40f5e4c968b80e8a59acbbb91b53}"
VERSION="${ORT_TAG#v}"
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
# The same Temurin release and the same cmake and ninja releases on both machines, each by the
# SHA-256 of that machine's file: of the JDK archive, the figure Adoptium publishes for it and the
# one the download comes to; of the wheels, the figure PyPI lists.
case "$(uname -s)-$(uname -m)" in
Darwin-arm64)
    SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
    # OpenJDK17U-jdk_aarch64_mac_hotspot_17.0.20.1_1.tar.gz
    JDK17_URL="https://api.adoptium.net/v3/binary/version/jdk-17.0.20.1%2B1/mac/aarch64/jdk/hotspot/normal/eclipse"
    JDK17_SHA256="196d13ba5f10414bef7f6a05a9b3f00edacb18ebacef2b99485db9e2ee18f0e8"
    JDK17_HOME="Contents/Home"
    CMAKE_SHA256="ad697643a00d9ba85179590a383c4f7401169b55ebf4b8b2938daf28c6bdeb6d" # macosx_10_10_universal2
    NINJA_SHA256="fd82e26c0706ad4ab88e5fdd26f3fab0a987a90f810160f6c322e752c6af298b" # macosx_10_9_universal2
    ;;
Linux-x86_64)
    if [ -n "${ANDROID_HOME:-}" ]; then
        SDK="$ANDROID_HOME"
    elif [ -d /opt/android-sdk ]; then
        SDK=/opt/android-sdk
    else
        SDK="$HOME/Android/Sdk"
    fi
    # OpenJDK17U-jdk_x64_linux_hotspot_17.0.20.1_1.tar.gz
    JDK17_URL="https://api.adoptium.net/v3/binary/version/jdk-17.0.20.1%2B1/linux/x64/jdk/hotspot/normal/eclipse"
    JDK17_SHA256="3808d1d15e3ec6bd5b84057fb5d84c33d8a1536a258146bcea2e603fc726e08e"
    JDK17_HOME=""
    CMAKE_SHA256="2f766bb46367e5e0559fa33184653754bce044583a06014dcaebf8e6dff8a1f1" # manylinux_2_17_x86_64
    NINJA_SHA256="65a24341b5ac09fcadcc37082660be40a94174e51a937fabf6e2cae26225fa2c" # manylinux_2_17_x86_64
    ;;
*)
    echo "no JDK, cmake or ninja is pinned for $(uname -s) $(uname -m)" >&2
    exit 1
    ;;
esac
NDK="${ANDROID_NDK_HOME:-$SDK/ndk/28.2.13676358}"
WORK="${WORK:-$(mktemp -d)}"
# python3.12 where there is one, as on the Mac the committed AAR was built on; a Linux
# distribution ships its own python3, which runs ORT's build scripts the same.
PYTHON="$(command -v python3.12 || command -v python3)"
# macOS has shasum; a Linux without Perl's has sha256sum, which reads and prints the same lines.
sha256() {
    if command -v shasum >/dev/null; then shasum -a 256 "$@"; else sha256sum "$@"; fi
}
if [ ! -d "$WORK/jdk17" ]; then
    mkdir -p "$WORK"
    curl -sSL -o "$WORK/jdk17.tar.gz" "$JDK17_URL"
    echo "$JDK17_SHA256  $WORK/jdk17.tar.gz" | sha256 -c - >/dev/null ||
        { echo "the JDK archive is not the one JDK17_SHA256 names" >&2; exit 1; }
    # Unpacked only once it has been checked, so a second run never meets half a JDK.
    mkdir -p "$WORK/jdk17"
    tar -xzf "$WORK/jdk17.tar.gz" -C "$WORK/jdk17"
fi
JAVA_HOME="$(ls -d "$WORK"/jdk17/*/"$JDK17_HOME" | head -1)"
JAVA_HOME="${JAVA_HOME%/}"
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"
# The desktop onnxruntime used by make_ops_config.py reports to Microsoft unless told not to.
export ORT_DISABLE_TELEMETRY=1

"$PYTHON" -m venv "$WORK/venv"
# Programs the build runs, so one release of each and no other file under its name: the releases
# "cmake>=3.28,<4" and "ninja" resolved to by PyPI's upload dates when the committed AAR was built,
# and the SHA-256 of this machine's wheels, from the case above. And flatbuffers, which ORT's
# operator reduction imports to read ops.config: one wheel for every machine, of the release ORT's
# own schema is generated by (cmake/deps.txt names v23.5.26). pip refuses anything else.
cat > "$WORK/requirements.txt" <<REQ
cmake==3.31.10 --hash=sha256:$CMAKE_SHA256
ninja==1.13.2 --hash=sha256:$NINJA_SHA256
flatbuffers==23.5.26 --hash=sha256:c0ff356da363087b915fde4b8b45bdda73432fc17cddb3c8157472eab1422ad1
REQ
"$WORK/venv/bin/pip" install --quiet --only-binary :all: --require-hashes -r "$WORK/requirements.txt"
export PATH="$WORK/venv/bin:$PATH"

[ -d "$WORK/src" ] || git clone --depth 1 --branch "$ORT_TAG" https://github.com/microsoft/onnxruntime.git "$WORK/src"
cd "$WORK/src"
BUILT_FROM="$(git rev-parse HEAD)"
if [ "$BUILT_FROM" != "$ORT_COMMIT" ]; then
    echo "$ORT_TAG is commit $BUILT_FROM here, not $ORT_COMMIT: a moved tag, or another release's ORT_COMMIT" >&2
    exit 1
fi

# The packaging script forces vcpkg with Microsoft's internal asset cache, which needs Microsoft's
# credentials; without the two flags the build takes its sources from cmake/deps.txt.
"$PYTHON" - <<'PY'
import pathlib


def patch(name, old, new):
    """Each change is looked for before it is made, and found made on a second run: a
    release that words a line differently stops here, not an hour into a build without it."""
    path = pathlib.Path(name)
    text = path.read_text()
    assert old in text or new in text, f"{name} changed: patch it again"
    path.write_text(text.replace(old, new))


aar = "tools/ci_build/github/android/build_aar_package.py"
patch(aar, '+ ["--config=" + build_config, "--use_vcpkg", "--use_vcpkg_ms_internal_asset_cache"]',
      '+ ["--config=" + build_config]')
# `gradle build` also compiles and runs the Java bindings' own tests and lint, whose dependencies
# are one more download each; the AAR needs only assembleRelease.
patch(aar, '[*gradle_command, "build"]', '[*gradle_command, "assembleRelease"]')
patch("cmake/onnxruntime_java.cmake", "${COMMON_GRADLE_ARGS}\n      build\n",
      "${COMMON_GRADLE_ARGS}\n      assembleRelease\n")
PY

# CMake's own downloader can fail its DNS lookups, so every dependency is fetched with curl
# into the mirror ORT looks in first (src/mirror/<host>/<path>), each checked against deps.txt's SHA-1.
"$PYTHON" - <<'PY'
import hashlib, os, subprocess
for line in open("cmake/deps.txt"):
    if not line.strip() or line.startswith("#"):
        continue
    name, url, sha1 = line.strip().split(";")
    target = "mirror/" + url.removeprefix("https://")
    os.makedirs(os.path.dirname(target), exist_ok=True)
    if not os.path.exists(target):
        subprocess.run(["curl", "-sSL", "--retry", "4", "-o", target, url], check=True)
    if hashlib.sha1(open(target, "rb").read()).hexdigest() != sha1:
        raise SystemExit(f"{name}: SHA-1 mismatch for {url}")
PY

# An outbound filter can keep the freshly fetched JDK off the network, so on a Mac with Android
# Studio the one artifact ORT's Java build downloads late (aapt2, for verifyReleaseResources) is put
# into the shared Gradle cache first with Studio's JDK. Elsewhere that build fetches its own aapt2.
STUDIO_JDK="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
if [ -d "$STUDIO_JDK" ]; then
    mkdir -p "$WORK/prefetch"
    printf "rootProject.name = 'prefetch'\n" > "$WORK/prefetch/settings.gradle"
    cat > "$WORK/prefetch/build.gradle" <<'GRADLE'
repositories { google() }
configurations { aapt2 }
dependencies { aapt2 'com.android.tools.build:aapt2:7.4.2-8841542:osx' }
tasks.register('prefetch') { doLast { configurations.aapt2.resolve() } }
GRADLE
    JAVA_HOME="$STUDIO_JDK" java/gradlew -p "$WORK/prefetch" --no-daemon --quiet prefetch
fi

"$WORK/venv/bin/python" tools/ci_build/github/android/build_aar_package.py \
    --build_dir "$WORK/build" --config Release \
    --android_sdk_path "$SDK" --android_ndk_path "$NDK" \
    --include_ops_by_config "$HERE/ops.config" "$HERE/settings.json"

AAR="$WORK/build/aar_out/Release/com/microsoft/onnxruntime/onnxruntime-android/$VERSION/onnxruntime-android-$VERSION.aar"
# --no_telemetry in settings.json is what keeps Microsoft's collector out. An AAR that carries any of
# it anyway goes no further than here: the collector's address or name in a library, a telemetry
# class in classes.jar, a permission or a provider in its manifest. OnnxRuntimeBuildTest reads the
# AAR again wherever the unit tests run; this holds builds that run none, F-Droid's among them.
"$PYTHON" -I - "$AAR" <<'PY'
import io, sys, zipfile
aar = zipfile.ZipFile(sys.argv[1])
markers = (b"mobile.events.data.microsoft.com", b"OneCollector")
found = [n for n in aar.namelist() if n.endswith(".so") and any(m in aar.read(n) for m in markers)]
found += [n for n in zipfile.ZipFile(io.BytesIO(aar.read("classes.jar"))).namelist() if "Telemetry" in n]
found += [tag for tag in ("uses-permission", "<provider") if tag.encode() in aar.read("AndroidManifest.xml")]
if found:
    raise SystemExit(f"telemetry in {sys.argv[1]}: {found}")
PY
mkdir -p "$ROOT/app/libs"
cp "$AAR" "$ROOT/app/libs/onnxruntime-android-$VERSION-pwnall.aar"
# The libraries name their source files by the build directory; README.md says what replaces it.
"$PYTHON" -I "$HERE/neutral_paths.py" "$ROOT/app/libs/onnxruntime-android-$VERSION-pwnall.aar" "$WORK"
# For the log: the AAR is not committed, so the run that made it is its record.
echo "built from $ORT_TAG, commit $BUILT_FROM"
sha256 "$ROOT/app/libs/onnxruntime-android-$VERSION-pwnall.aar"
