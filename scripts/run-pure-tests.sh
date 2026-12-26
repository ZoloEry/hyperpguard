#!/bin/sh
# 纯函数断言：把不依赖设备的类编到 JVM 上跑一遍。
#
# 为什么单独一个脚本：这些逻辑错了不会崩、不会报错，只会在真机上「显示得不对」，
# 装机验证很难发现；放在构建前跑，几秒钟就能拦住。
#
# 依赖：只需要 JDK 17+（CI 在 Set up JDK 之后跑）与仓库自带的 libxposed API。
# Android 类型用最小桩代替，不需要 Android SDK；NetGuard 测试不安装真实 hook 或联网。
#
# 用法：sh scripts/run-pure-tests.sh
set -e

ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

SRC=src/io/github/vivibibi30/hyperpguard
OUT=build/pure-test
STUB_SRC="$OUT/stub-src"

rm -rf "$OUT"
mkdir -p "$OUT" "$STUB_SRC/android/util"

cat > "$STUB_SRC/android/util/Log.java" <<'EOF'
package android.util;

/** 只给纯函数测试用的最小桩：被调到时什么也不做 */
public final class Log {
    private Log() {
    }

    public static int v(String tag, String msg) { return 0; }
    public static int d(String tag, String msg) { return 0; }
    public static int i(String tag, String msg) { return 0; }
    public static int w(String tag, String msg) { return 0; }
    public static int e(String tag, String msg) { return 0; }
}
EOF

# libxposed 的方法签名引用这三个 Android 类型；测试只需能解析类型，不调用其方法。
mkdir -p "$STUB_SRC/android/content/pm" "$STUB_SRC/android/os"
printf 'package android.content; public interface SharedPreferences {}\n' \
  > "$STUB_SRC/android/content/SharedPreferences.java"
printf 'package android.content.pm; public class ApplicationInfo {}\n' \
  > "$STUB_SRC/android/content/pm/ApplicationInfo.java"
printf 'package android.os; public class ParcelFileDescriptor {}\n' \
  > "$STUB_SRC/android/os/ParcelFileDescriptor.java"

mkdir -p "$STUB_SRC/android/net"
cat > "$STUB_SRC/android/net/InetAddresses.java" <<'EOF'
package android.net;

/** Numeric-only JVM stand-in, with a counter to verify use of the unhooked parser. */
public final class InetAddresses {
    public static int calls;

    public static java.net.InetAddress parseNumericAddress(String address) {
        calls++;
        // Android's parser does not strip URL brackets. Do not let the JDK hide that difference.
        if (address.indexOf(':') < 0 || address.startsWith("[") || address.endsWith("]")) {
            throw new IllegalArgumentException("Expected an unbracketed IPv6 literal");
        }
        try {
            return java.net.InetAddress.getByName(address);
        } catch (java.net.UnknownHostException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
EOF

javac --release 11 -encoding UTF-8 -nowarn -d "$OUT" $(find "$STUB_SRC" -name '*.java')

CP="$OUT:$ROOT/libs/libxposed-api.jar"
javac --release 11 -encoding UTF-8 -nowarn -cp "$CP" -d "$OUT" \
  "$SRC/Logs.java" \
  "$SRC/ConfigCodec.java" \
  "$SRC/ConfigSync.java" \
  "$SRC/Shell.java" \
  "$SRC/LogTools.java" \
  "$SRC/NetGuard.java" \
  scripts/PureTest.java \
  scripts/NetGuardTest.java \
  scripts/fixtures/okhttp3/Dns.java

java -cp "$CP" io.github.vivibibi30.hyperpguard.PureTest
java -cp "$CP" io.github.vivibibi30.hyperpguard.NetGuardTest
