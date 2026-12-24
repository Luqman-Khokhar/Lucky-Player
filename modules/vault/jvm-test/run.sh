#!/usr/bin/env bash
# Runs the pure-JVM vault tests with the Kotlin compiler that ships inside a Gradle distribution.
set -euo pipefail
cd "$(dirname "$0")/.."
jar="$(ls -d "$HOME"/.gradle/wrapper/dists/gradle-9.*/*/gradle-9.*/lib/kotlin-compiler-embeddable-*.jar | tail -1)"
lib="$(dirname "$jar")"
stdlib="$(ls "$lib"/kotlin-stdlib-[0-9]*.jar | head -1)"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
src=android/src/main/java/expo/modules/vault
for test in jvm-test/*Test.kt; do
  name="$(basename "$test" .kt)"
  java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$stdlib" \
    -d "$out/$name" $(find "$src/crypto" "$src/storage" -name '*.kt') "$test"
  java -cp "$out/$name:$stdlib" "${name}Kt"
done
