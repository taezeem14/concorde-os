#!/usr/bin/env sh
# Self-bootstrapping Gradle 8.10.2 wrapper script for ConcordeOS.
set -eu

PRG="$0"
while [ -h "$PRG" ]; do
    ls_out=$(ls -ld "$PRG")
    link=${ls_out#*-> }
    case "$link" in
        /*) PRG="$link" ;;
        *) PRG="$(dirname "$PRG")/$link" ;;
    esac
done

APP_HOME=$(CDPATH='' cd -- "$(dirname "$PRG")" && pwd -P)
APP_BASE_NAME=$(basename "$0")
WRAPPER_DIR="$APP_HOME/gradle/wrapper"
WRAPPER_JAR="$WRAPPER_DIR/gradle-wrapper.jar"
WRAPPER_URL="https://raw.githubusercontent.com/gradle/gradle/v8.10.2/gradle/wrapper/gradle-wrapper.jar"

if [ ! -s "$WRAPPER_JAR" ]; then
    mkdir -p "$WRAPPER_DIR"
    TMP_JAR="$WRAPPER_JAR.tmp.$$"
    if command -v curl >/dev/null 2>&1; then
        curl -fsSL "$WRAPPER_URL" -o "$TMP_JAR"
    elif command -v python3 >/dev/null 2>&1; then
        python3 -c "import sys, urllib.request; urllib.request.urlretrieve(sys.argv[1], sys.argv[2])" "$WRAPPER_URL" "$TMP_JAR"
    elif command -v python >/dev/null 2>&1; then
        python -c "import sys, urllib.request; urllib.request.urlretrieve(sys.argv[1], sys.argv[2])" "$WRAPPER_URL" "$TMP_JAR"
    elif command -v wget >/dev/null 2>&1; then
        wget -qO "$TMP_JAR" "$WRAPPER_URL"
    else
        echo "ERROR: Cannot bootstrap gradle-wrapper.jar (need curl, python3, python, or wget)." >&2
        exit 1
    fi
    mv "$TMP_JAR" "$WRAPPER_JAR"
fi

if [ -n "${JAVA_HOME:-}" ]; then
    if [ -x "$JAVA_HOME/jre/sh/java" ]; then
        JAVACMD="$JAVA_HOME/jre/sh/java"
    else
        JAVACMD="$JAVA_HOME/bin/java"
    fi
    if [ ! -x "$JAVACMD" ]; then
        echo "ERROR: JAVA_HOME is set to an invalid directory: $JAVA_HOME" >&2
        exit 1
    fi
else
    JAVACMD="java"
    if ! command -v "$JAVACMD" >/dev/null 2>&1; then
        echo "ERROR: JAVA_HOME is not set and no 'java' command could be found in PATH." >&2
        exit 1
    fi
fi

exec "$JAVACMD" \
    -Xmx64m \
    -Xms64m \
    "-Dorg.gradle.appname=$APP_BASE_NAME" \
    -classpath "$WRAPPER_JAR" \
    org.gradle.wrapper.GradleWrapperMain \
    "$@"
