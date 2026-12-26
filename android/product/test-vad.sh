#!/bin/bash
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
src="$root/android/product"
studio=${THAIBRIDGE_ANDROID_STUDIO:-/Applications/Android Studio.app/Contents}
java_home=${JAVA_HOME:-"$studio/jbr/Contents/Home"}
kotlin="$studio/plugins/Kotlin/kotlinc"
jdbc="$studio/plugins/android/lib/sqlite-jdbc-3.34.0.jar"
sdk=${ANDROID_HOME:-"$HOME/Library/Android/sdk"}
jni="$sdk/ndk/28.2.13676358/toolchains/llvm/prebuilt/darwin-x86_64/sysroot/usr/include"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

xcrun clang -dynamiclib -O2 -Wall -Wextra -Werror \
  -idirafter "$jni" -I"$root/shared/audio" \
  "$root/shared/audio/vad.c" "$src/native/vad_jni.c" -o "$tmp/libthaibridge_audio.dylib"
"$java_home/bin/java" -cp "$kotlin/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -kotlin-home "$kotlin" \
  -no-reflect -jvm-target 1.8 -d "$tmp/tests.jar" "$root/prototype/wo002b1/src/Edge.kt" "$src"/core/*.kt \
  "$src/test/CoreTests.kt" "$src/test/LegacyTranscription.kt" "$src/test/VadTests.kt" "$src/test/Ui02Tests.kt" "$src/test/MergeTests.kt" "$src/test/QuickConversationTests.kt" "$src/test/VocabularyTests.kt"
classpath="$tmp/tests.jar:$kotlin/lib/kotlin-stdlib.jar:$jdbc"
"$java_home/bin/java" -Djava.library.path="$tmp" -cp "$classpath" org.thaibridge.app.VadTestsKt "$tmp"
"$java_home/bin/java" -cp "$classpath" org.thaibridge.app.CoreTestsKt "$tmp"
"$java_home/bin/java" -cp "$classpath" org.thaibridge.app.Ui02TestsKt "$tmp"
"$java_home/bin/java" -cp "$classpath" org.thaibridge.app.MergeTestsKt "$tmp"
"$java_home/bin/java" -cp "$classpath" org.thaibridge.app.QuickConversationTestsKt "$tmp"
"$java_home/bin/java" -cp "$classpath" org.thaibridge.app.VocabularyTestsKt
