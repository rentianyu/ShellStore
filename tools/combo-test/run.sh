#!/bin/sh
# 组合卡片纯逻辑单测：序列化往返、校验、游标推进、文案、脚本导出
# 用法：
#   KOTLINC="sh /sandbox/workspace/deps/kotlinc/kotlinc.sh" \
#   KOTLIN_STDLIB="/sandbox/workspace/deps/kotlinc/jars/kotlin-stdlib-2.4.21.jar" \
#   sh tools/combo-test/run.sh
set -e
cd "$(dirname "$0")/../.."
KOTLINC=${KOTLINC:-kotlinc}
STDLIB=${KOTLIN_STDLIB:-}
CORE=app/src/main/java/com/xbta/shellstore/core

OUT=$(mktemp -d)
$KOTLINC $CORE/JsonLite.kt $CORE/Combo.kt $CORE/ComboPlan.kt tools/combo-test/ComboTest.kt -d "$OUT"
java -cp "$OUT${STDLIB:+:$STDLIB}" ComboTestKt
