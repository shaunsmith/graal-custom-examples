#!/usr/bin/env bash
set -euo pipefail

BENCHMARK_DIR="$(cd -- "$(dirname -- "$0")" && pwd -P)"
ROOT="$(cd -- "$BENCHMARK_DIR/.." && pwd -P)"
SDKMAN_JAVA="${SDKMAN_CANDIDATES_DIR:-$HOME/.sdkman/candidates}/java"
GRAAL_JDK="${BENCH_GRAAL_JDK:-$SDKMAN_JAVA/25.6.5.1-graal}"
TEMURIN_JDK="${BENCH_TEMURIN_JDK:-$SDKMAN_JAVA/25.0.5.1+2-tem}"
REUSE_BUILD=
variants=()
while [[ $# -gt 0 ]]; do
  case "$1" in
    --reuse-build)
      REUSE_BUILD="$(cd -- "${2:?Missing build directory}" && pwd -P)"
      shift 2
      ;;
    --native)
      case "${2:-}" in
        os|o3|os-no-jit) variants+=("$2") ;;
        *) echo "Choose os, o3, or os-no-jit after --native." >&2; exit 1 ;;
      esac
      shift 2
      ;;
    *)
      echo "Usage: $0 [--reuse-build DIRECTORY | --native NAME ...]" >&2
      exit 1
      ;;
  esac
done
if [[ -n "$REUSE_BUILD" && ${#variants[@]} -gt 0 ]]; then
  echo "Use either --reuse-build or --native." >&2
  exit 1
fi
if [[ ${#variants[@]} -eq 0 ]]; then
  variants=(os o3 os-no-jit)
fi

if [[ ! -x "$GRAAL_JDK/bin/native-image" || ! -x "$TEMURIN_JDK/bin/java" ]]; then
  echo "Install the documented JDKs or set BENCH_GRAAL_JDK and BENCH_TEMURIN_JDK." >&2
  exit 1
fi
GRAAL_JDK="$(cd -- "$GRAAL_JDK" && pwd -P)"
TEMURIN_JDK="$(cd -- "$TEMURIN_JDK" && pwd -P)"

# Keep the regular project targets and SDKMAN's active JDK untouched.
unset DYLD_LIBRARY_PATH LD_LIBRARY_PATH JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS _JAVA_OPTIONS
unset NATIVE_IMAGE_OPTIONS GRAALVM_QUICK_BUILD
mkdir -p "$BENCHMARK_DIR/target"
BUILD_DIR="$(mktemp -d "$BENCHMARK_DIR/target/build.XXXXXX")"
mkdir "$BUILD_DIR/images"
echo "Build directory: $BUILD_DIR"
"$GRAAL_JDK/bin/native-image" --version > "$BUILD_DIR/graal-version.txt" 2>&1
"$TEMURIN_JDK/bin/java" -version > "$BUILD_DIR/temurin-version.txt" 2>&1
if ! rg -q 'Oracle GraalVM 25\.6' "$BUILD_DIR/graal-version.txt" ||
   ! rg -q 'Temurin-25\.0\.5\.1\+2' "$BUILD_DIR/temurin-version.txt"; then
  cat "$BUILD_DIR/graal-version.txt" "$BUILD_DIR/temurin-version.txt" >&2
  echo "The comparison requires Oracle GraalVM 25.6 and Temurin 25.0.5.1+2." >&2
  exit 1
fi

build_with() {
  local jdk="$1" log="$2"
  shift 2
  if ! env JAVA_HOME="$jdk" PATH="$jdk/bin:$PATH" "$@" > "$log" 2>&1; then
    tail -60 "$log" >&2
    echo "Build failed. See $log" >&2
    return 1
  fi
}

APP="$BUILD_DIR/examples/mn-hello"
mkdir -p "$APP" "$BUILD_DIR/graal-mn"
cp -R "$ROOT/examples/mn-hello/src" "$ROOT/examples/mn-hello/"{pom.xml,aot-jar.properties,build-jlink-image.sh} "$APP/"
cp -R "$ROOT/graal-mn/src" "$ROOT/graal-mn/"{pom.xml,build-jlink-image.sh} "$BUILD_DIR/graal-mn/"

if [[ -n "$REUSE_BUILD" ]]; then
  # Use the exact same Hello JARs and existing packages for a one-variant extension.
  cmp "$REUSE_BUILD/graal-version.txt" "$BUILD_DIR/graal-version.txt"
  cmp "$REUSE_BUILD/temurin-version.txt" "$BUILD_DIR/temurin-version.txt"
  diff -qr "$REUSE_BUILD/examples/mn-hello/src" "$APP/src"
  diff -qr "$REUSE_BUILD/graal-mn/src" "$BUILD_DIR/graal-mn/src"
  mkdir "$APP/target"
  cp "$REUSE_BUILD/examples/mn-hello/target/"{hello-0.1.jar,original-hello-0.1.jar} "$APP/target/"
  cp -RP "$REUSE_BUILD/images/"{temurin-c2,native-os,native-o3} "$BUILD_DIR/images/"
  cp "$REUSE_BUILD/"{temurin-c2,native-os,native-o3,link-os,link-o3,smoke-os,smoke-o3}.log "$BUILD_DIR/"
  variants=(os-no-jit)
else
  echo "Building the app and linked Temurin JVM..."
  build_with "$TEMURIN_JDK" "$BUILD_DIR/temurin-c2.log" "$APP/build-jlink-image.sh"
  mv "$APP/target/jlink-image/runtime" "$BUILD_DIR/images/temurin-c2"
fi

for variant in "${variants[@]}"; do
  runtime_jit=-H:+GraalJITCompileAtRuntime
  case "$variant" in
    os) optimization=-Os ;;
    o3) optimization=-O3 ;;
    os-no-jit) optimization=-Os; runtime_jit=-H:-GraalJITCompileAtRuntime ;;
  esac
  # A clean Maven target ensures the executable and its shims match this level.
  echo "Building graal-mn $optimization $runtime_jit (log: $BUILD_DIR/native-$variant.log)..."
  build_with "$GRAAL_JDK" "$BUILD_DIR/native-$variant.log" \
    mvn -B -f "$BUILD_DIR/graal-mn/pom.xml" -Pnative "-Dgraal-mn.optimization=$optimization" \
    "-Dgraal-mn.runtime-jit=$runtime_jit" clean package
  build_with "$GRAAL_JDK" "$BUILD_DIR/link-$variant.log" \
    env MN_JLINK_SKIP_BUILD=1 "$BUILD_DIR/graal-mn/build-jlink-image.sh"
  mv "$BUILD_DIR/graal-mn/target/jlink-image/runtime" "$BUILD_DIR/images/native-$variant"
  # The smoke test log is a build artifact. Exclude it from measured image size.
  mv "$BUILD_DIR/images/native-$variant/hello-smoke-test.log" "$BUILD_DIR/smoke-$variant.log"
done

printf '%s\n' "${BUILD_DIR##*/}" > "$BENCHMARK_DIR/target/latest-build"
echo "Benchmark images: $BUILD_DIR/images"
