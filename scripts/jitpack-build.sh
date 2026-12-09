#!/usr/bin/env bash
set -euo pipefail

# The legacy JitPack image provides Python 3.5, which cannot run the
# pinned SPIRV-Tools generators. Keep this build-only runtime reproducible.
work_directory="$(mktemp -d)"
trap 'rm -rf "$work_directory"' EXIT
python_archive="$work_directory/python.tar.gz"
curl --fail --location --retry 3 \
  'https://github.com/astral-sh/python-build-standalone/releases/download/20261124/cpython-3.12.16%2B20261124-x86_64-unknown-linux-gnu-install_only_stripped.tar.gz' \
  --output "$python_archive"
printf '%s  %s\n' \
  '7e1adaea26c959d13aa1120be1ae62a1ea1bb52adcb382679fffe9217e22adff' \
  "$python_archive" | sha256sum --check --status
tar -xzf "$python_archive" -C "$work_directory"
export PATH="$work_directory/python/bin:$PATH"
export Python3_ROOT_DIR="$work_directory/python"
python3 --version

# libpag's vendor tools require Node.js. Use a build compatible with the legacy image's glibc.
node_archive="$work_directory/node.tar.xz"
curl --fail --location --retry 3 \
  'https://unofficial-builds.nodejs.org/download/release/v22.23.5/node-v22.23.5-linux-x64-glibc-217.tar.xz' \
  --output "$node_archive"
printf '%s  %s\n' \
  '6f7345b0bccaba0d6d8e435904f604f7b56f12bf962941b39a21f1fee77f084d' \
  "$node_archive" | sha256sum --check --status
mkdir "$work_directory/node"
tar -xJf "$node_archive" -C "$work_directory/node" --strip-components=1
export PATH="$work_directory/node/bin:$PATH"
node --version
npm install --global --prefix "$work_directory/pag-tools" depsync@1.3.12
export PATH="$work_directory/pag-tools/bin:$PATH"

pag_source="$work_directory/libpag"
GIT_LFS_SKIP_SMUDGE=1 git clone --branch v4.5.106 --depth 1 \
  https://github.com/Tencent/libpag.git "$pag_source"
if [[ "$(git -C "$pag_source" rev-parse HEAD)" != 611f3fc6bd4190d8ce2c2002dccefeae930c61ef ]]; then
  printf '%s\n' 'libpag v4.5.106 does not match the pinned source revision.' >&2
  exit 1
fi
(cd "$pag_source" && GIT_LFS_SKIP_SMUDGE=1 depsync)
patch -d "$pag_source" -p1 --batch < pag/patches/libpag-v4.5.106-android.patch

# The AGP build and libpag's vendor builds both need the SDK's CMake and Ninja.
sdk_root="${ANDROID_HOME:?JitPack ANDROID_HOME is required}"
cmake_bin="$sdk_root/cmake/3.22.1/bin"
if [[ ! -x "$cmake_bin/ninja" ]]; then
  sdk_ninja=""
  if [[ -d "$sdk_root/cmake" ]]; then
    sdk_ninja="$(find "$sdk_root/cmake" -path '*/bin/ninja' -print -quit)"
  fi
  if [[ -n "$sdk_ninja" && -x "$sdk_ninja" ]]; then
    cmake_bin="$(dirname "$sdk_ninja")"
  else
    sdkmanager="$(command -v sdkmanager || true)"
    if [[ -z "$sdkmanager" && -d "$sdk_root/cmdline-tools" ]]; then
      sdkmanager="$(find "$sdk_root/cmdline-tools" -path '*/bin/sdkmanager' -print -quit)"
    fi
    if [[ -z "$sdkmanager" && -x "$sdk_root/tools/bin/sdkmanager" ]]; then
      sdkmanager="$sdk_root/tools/bin/sdkmanager"
    fi
    "${sdkmanager:?Android SDK command-line tools are required}" \
      --sdk_root="$sdk_root" 'cmake;3.22.1'
  fi
fi
export PATH="$cmake_bin:$PATH"
cmake --version
ninja --version

# Publishing builds the release variants of every library without compiling
# the sample applications or the unused debug native variants.
./gradlew publishToMavenLocal \
  -Pgroup="${GROUP:?JitPack GROUP is required}" \
  -Pversion="${VERSION:?JitPack VERSION is required}" \
  -PpagSourceDir="$pag_source" \
  --console=plain

entries="$(jar tf pag/build/outputs/aar/pag-release.aar)"
for abi in arm64-v8a armeabi-v7a x86 x86_64; do
  if ! grep -Fxq "jni/$abi/libpag.so" <<< "$entries"; then
    printf 'PAG AAR is missing libpag.so for %s\n' "$abi" >&2
    exit 1
  fi
done
printf '%s\n' 'Verified the PAG AAR contains all four Android ABIs.'
