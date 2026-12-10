#!/usr/bin/env bash
set -euo pipefail

APP_DIR="$(cd -- "$(dirname -- "$0")" && pwd)"
TARGET_DIR="$APP_DIR/target"
FAT_JAR="$TARGET_DIR/hello-0.1.jar"
IMAGE_DIR="$TARGET_DIR/jlink-image"

: "${JAVA_HOME:?Set JAVA_HOME to the GraalVM 25.6 JDK used for graal-mn}"
JAVA_HOME="$(cd -- "$JAVA_HOME" && pwd -P)"
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"
unset DYLD_LIBRARY_PATH LD_LIBRARY_PATH

mvn -f "$APP_DIR/pom.xml" package

JDK_MODULES="$("$JAVA_HOME/bin/jdeps" \
  --multi-release 25 \
  --ignore-missing-deps \
  --print-module-deps \
  "$FAT_JAR")"

# Keep the previous image until the replacement has been linked and packaged.
STAGING_DIR="$(mktemp -d "$TARGET_DIR/jlink-staging.XXXXXX")"
trap 'rm -rf "$STAGING_DIR"' EXIT
RUNTIME_DIR="$STAGING_DIR/runtime"

echo "Linking JDK modules: $JDK_MODULES"
"$JAVA_HOME/bin/jlink" \
  --module-path "$JAVA_HOME/jmods" \
  --add-modules "$JDK_MODULES" \
  --strip-debug \
  --no-header-files \
  --no-man-pages \
  --compress=zip-0 \
  --output "$RUNTIME_DIR"

mkdir -p "$RUNTIME_DIR/app"
cp "$FAT_JAR" "$RUNTIME_DIR/app/hello.jar"

cat > "$RUNTIME_DIR/bin/run-hello" <<'RUN_HELLO'
#!/usr/bin/env bash
set -euo pipefail

RUNTIME_DIR="$(cd -- "$(dirname -- "$0")/.." && pwd)"
unset DYLD_LIBRARY_PATH LD_LIBRARY_PATH
exec "$RUNTIME_DIR/bin/java" -jar "$RUNTIME_DIR/app/hello.jar" "$@"
RUN_HELLO
chmod +x "$RUNTIME_DIR/bin/run-hello"

mkdir -p "$IMAGE_DIR"
rm -rf "$IMAGE_DIR/runtime"
mv "$RUNTIME_DIR" "$IMAGE_DIR/runtime"
du -sh "$IMAGE_DIR/runtime"
