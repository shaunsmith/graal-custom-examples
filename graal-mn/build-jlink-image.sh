#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "$0")" && pwd)"
WORKSPACE_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
HELLO_DIR="$WORKSPACE_ROOT/examples/mn-hello"
APP_JAR="$HELLO_DIR/target/original-hello-0.1.jar"
FAT_APP_JAR="$HELLO_DIR/target/hello-0.1.jar"
IMAGE_DIR="$SCRIPT_DIR/target/jlink-image"
RUNTIME_DIR="$IMAGE_DIR/runtime"

JAVA_HOME="$(printenv JAVA_HOME || true)"
if [[ -z "$JAVA_HOME" ]]; then
  echo "Set JAVA_HOME to GraalVM 25.6 (GraalVM 25i)." >&2
  exit 1
fi
JAVA_HOME="$(cd -- "$JAVA_HOME" && pwd -P)"
export JAVA_HOME
PATH="$(printenv PATH || true)"
export PATH="$JAVA_HOME/bin:$PATH"

for tool in java jlink jdeps native-image; do
  if [[ ! -x "$JAVA_HOME/bin/$tool" ]]; then
    echo "Required GraalVM tool not found: $JAVA_HOME/bin/$tool" >&2
    exit 1
  fi
done
if ! command -v mvn >/dev/null 2>&1; then
  echo "Maven is required on PATH." >&2
  exit 1
fi
if ! command -v curl >/dev/null 2>&1; then
  echo "curl is required to verify the generated image." >&2
  exit 1
fi

GRAAL_VERSION="$("$JAVA_HOME/bin/native-image" --version 2>&1)"
if [[ "$GRAAL_VERSION" != *"GraalVM"* || "$GRAAL_VERSION" != *"25.6"* ]]; then
  echo "Expected GraalVM 25.6 (GraalVM 25i), found:" >&2
  echo "$GRAAL_VERSION" >&2
  exit 1
fi

case "$(uname -s)" in
  Darwin|Linux) ;;
  *)
    echo "This script supports macOS and Linux native-image outputs." >&2
    exit 1
    ;;
esac

SKIP_BUILD="$(printenv MN_JLINK_SKIP_BUILD || true)"
if [[ "$SKIP_BUILD" == "1" ]]; then
  echo "Reusing existing app and custom runtime build artifacts..."
else
  echo "Building the Micronaut Hello app JAR..."
  env -u DYLD_LIBRARY_PATH -u LD_LIBRARY_PATH \
    mvn -f "$HELLO_DIR/pom.xml" package

  echo "Building the GraalVM Micronaut custom runtime..."
  env -u DYLD_LIBRARY_PATH -u LD_LIBRARY_PATH \
    mvn -f "$SCRIPT_DIR/pom.xml" -Pnative package
fi

if [[ ! -f "$APP_JAR" ]]; then
  echo "Application JAR was not produced: $APP_JAR" >&2
  exit 1
fi
if [[ ! -f "$FAT_APP_JAR" ]]; then
  echo "Shaded application JAR was not produced: $FAT_APP_JAR" >&2
  exit 1
fi
if [[ ! -x "$SCRIPT_DIR/target/graal-mn" ]]; then
  echo "Native Micronaut runtime was not produced: $SCRIPT_DIR/target/graal-mn" >&2
  exit 1
fi

rm -rf "$IMAGE_DIR"

# The shaded JAR contains the app and its full Micronaut runtime dependency
# graph, so jdeps can identify the JDK modules they use without unresolved
# optional module descriptors from individual framework JARs.
JDK_MODULES="$("$JAVA_HOME/bin/jdeps" \
  --multi-release 25 \
  --ignore-missing-deps \
  --print-module-deps \
  "$FAT_APP_JAR")"

# Link JRT classes and JDK libraries for the native runtime without bundling HotSpot.
echo "Linking JDK modules: $JDK_MODULES"
"$JAVA_HOME/bin/jlink" \
  --module-path "$JAVA_HOME/jmods" \
  --add-modules "$JDK_MODULES" \
  --strip-debug \
  --no-header-files \
  --no-man-pages \
  --compress=zip-0 \
  --strip-native-commands \
  --exclude-files 'glob:**/libjvm.*,glob:**/libjvmcicompiler.*' \
  --output "$RUNTIME_DIR"

mkdir -p "$RUNTIME_DIR/app" "$RUNTIME_DIR/bin"
cp "$APP_JAR" "$RUNTIME_DIR/app/hello.jar"
cp "$SCRIPT_DIR/target/graal-mn" "$RUNTIME_DIR/bin/graal-mn"

# Native Image emits libjava/libjvm shims beside its executable. Keep them
# ahead of the linked JDK libraries when the custom runtime starts.
SHIM_FILES=("$SCRIPT_DIR"/target/libjava.* "$SCRIPT_DIR"/target/libjvm.*)
for shim in "${SHIM_FILES[@]}"; do
  if [[ -f "$shim" ]]; then
    cp "$shim" "$RUNTIME_DIR/bin/"
  fi
done

# Retain GraalVM's additional math library if the distribution supplies it.
for library in "$JAVA_HOME"/lib/libsleef.*; do
  if [[ -f "$library" ]]; then
    cp "$library" "$RUNTIME_DIR/lib/"
  fi
done

cat > "$RUNTIME_DIR/bin/run-hello" <<'RUN_HELLO'
#!/usr/bin/env bash
set -euo pipefail
RUNTIME_DIR="$(cd -- "$(dirname -- "$0")/.." && pwd)"
export JAVA_HOME="$RUNTIME_DIR"
export DYLD_LIBRARY_PATH="$RUNTIME_DIR/bin:$RUNTIME_DIR/lib"
export LD_LIBRARY_PATH="$RUNTIME_DIR/bin:$RUNTIME_DIR/lib"
exec "$RUNTIME_DIR/bin/graal-mn" \
  -Djava.home="$RUNTIME_DIR" \
  -jar "$RUNTIME_DIR/app/hello.jar" \
  "$@"
RUN_HELLO
chmod +x "$RUNTIME_DIR/bin/run-hello"

PORT="$(printenv MN_JLINK_PORT || true)"
WAIT_SECONDS="$(printenv MN_JLINK_WAIT_SECONDS || true)"
if [[ -z "$PORT" ]]; then PORT=18080; fi
if [[ -z "$WAIT_SECONDS" ]]; then WAIT_SECONDS=45; fi
LOG_FILE="$RUNTIME_DIR/hello-smoke-test.log"
URL="http://127.0.0.1:$PORT/hello/"

echo "Starting the app from the generated jlink image on port $PORT..."
"$RUNTIME_DIR/bin/run-hello" "--micronaut.server.port=$PORT" >"$LOG_FILE" 2>&1 &
SERVER_PID=$!
cleanup() {
  if kill -0 "$SERVER_PID" 2>/dev/null; then
    kill "$SERVER_PID" 2>/dev/null || true
    wait "$SERVER_PID" 2>/dev/null || true
  fi
}
trap cleanup EXIT

RESPONSE=""
for ((second = 0; second < WAIT_SECONDS; second++)); do
  if ! kill -0 "$SERVER_PID" 2>/dev/null; then
    break
  fi
  RESPONSE="$(curl --noproxy '*' --silent --show-error --fail --max-time 2 "$URL" 2>/dev/null || true)"
  if [[ "$RESPONSE" == "Hello from Micronaut" ]]; then
    break
  fi
  sleep 1
done

if [[ "$RESPONSE" != "Hello from Micronaut" ]]; then
  echo "jlink image smoke test failed: GET $URL returned '${RESPONSE:-no response}'." >&2
  echo "Server log: $LOG_FILE" >&2
  cat "$LOG_FILE" >&2
  exit 1
fi

echo "Verified $URL -> $RESPONSE"
echo "Image: $RUNTIME_DIR"
