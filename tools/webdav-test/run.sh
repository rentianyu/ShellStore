#!/bin/sh
# WebDAV 地址拼接 + 手写 HTTP（MKCOL）的桌面单测，不依赖 android
# 用法：
#   sh tools/webdav-test/run.sh
# 可选在线用例：WEBDAV_URL=https://dav.jianguoyun.com/dav/shellstore \
#              WEBDAV_USER=... WEBDAV_PASS=... sh tools/webdav-test/run.sh
# 找不到默认编译器时，用 KOTLINC="sh /path/to/kotlinc.sh" 指定。
set -e
cd "$(dirname "$0")/../.."
KOTLINC=${KOTLINC:-}
if [ -z "$KOTLINC" ]; then
  if [ -x /tmp/deps/kotlinc/kotlinc.sh ]; then
    KOTLINC="sh /tmp/deps/kotlinc/kotlinc.sh"
    KT_HOME=/tmp/deps/kotlinc
  elif [ -x /sandbox/workspace/deps/kotlinc/kotlinc.sh ]; then
    KOTLINC="sh /sandbox/workspace/deps/kotlinc/kotlinc.sh"
    KT_HOME=/sandbox/workspace/deps/kotlinc
  else
    KOTLINC=kotlinc
  fi
fi
STDLIB=${KOTLIN_STDLIB:-${KT_HOME:+$KT_HOME/jars/kotlin-stdlib-2.4.21.jar}}
CORE=app/src/main/java/com/xbta/shellstore/core
OUT=$(mktemp -d)
$KOTLINC $CORE/WebDavPath.kt $CORE/WebDavHttp.kt tools/webdav-test/WebDavHttpTest.kt -d "$OUT"
java -cp "$OUT${STDLIB:+:$STDLIB}" WebDavHttpTestKt
