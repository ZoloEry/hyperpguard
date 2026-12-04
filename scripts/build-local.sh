#!/bin/sh
# 本地一键打包：自动准备 android.jar / build-tools / 签名，然后调用 build.sh
#
#   sh scripts/build-local.sh
#   OUT_DIR=/sdcard/Documents/Eta sh scripts/build-local.sh   # 额外复制一份到指定目录
#   SIGNING_ENV=/path/signing.env sh scripts/build-local.sh   # 显式指定签名配置
#   HPG_CACHE=/path/cache sh scripts/build-local.sh           # 改缓存位置（默认 ~/.cache/hyperpguard-build）
#
# 与 CI 的区别只在工具来源：CI 每次现下，这里下完就缓存，第二次起离线可构建。
# aarch64 / arm 上会自动用 qemu 跑 x86-64 的 aapt2 与 zipalign（缺依赖时用 apt 装）。
set -e

ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

CACHE=${HPG_CACHE:-$HOME/.cache/hyperpguard-build}
BT_URL=https://dl.google.com/android/repository/build-tools_r35_linux.zip
AJ_URLS="https://dl.google.com/android/repository/platform-35_r02.zip \
https://dl.google.com/android/repository/platform-35-ext15_r01.zip \
https://dl.google.com/android/repository/platform-34_r03.zip"

say() { printf '%s\n' "$*"; }
die() { printf '错误：%s\n' "$*" >&2; exit 1; }
need() { command -v "$1" >/dev/null 2>&1; }

need javac || die "缺少 javac（JDK 11+），先装 openjdk"
need curl || die "缺少 curl"
need unzip || die "缺少 unzip"
mkdir -p "$CACHE"

# ---- android.jar -----------------------------------------------------------
AJ=${ANDROID_JAR:-}
if [ -z "$AJ" ] || [ ! -f "$AJ" ]; then
    AJ=$CACHE/android.jar
    if [ ! -f "$AJ" ]; then
        say "[1/4] 下载 android.jar"
        ok=0
        for u in $AJ_URLS; do
            say "      try $u"
            if curl -sSL --max-time 300 -o "$CACHE/platform.zip" "$u" \
                && unzip -tq "$CACHE/platform.zip" >/dev/null 2>&1; then
                rm -rf "$CACHE/sdk" && mkdir -p "$CACHE/sdk"
                unzip -q "$CACHE/platform.zip" -d "$CACHE/sdk"
                found=$(find "$CACHE/sdk" -name android.jar | head -1)
                if [ -n "$found" ]; then
                    cp "$found" "$AJ"
                    ok=1
                    break
                fi
            fi
        done
        [ "$ok" = 1 ] || die "android.jar 下载失败，可手动设置 ANDROID_JAR 指向已有的 android.jar"
    else
        say "[1/4] 复用缓存 android.jar: $AJ"
    fi
else
    say "[1/4] 使用已有 android.jar: $AJ"
fi

# ---- build-tools -----------------------------------------------------------
BT=${HPG_BT:-}
if [ -z "$BT" ] || [ ! -x "$BT/d8" ]; then
    cached=$(find "$CACHE/bt" -type f -name d8 2>/dev/null | head -1)
    if [ -n "$cached" ]; then
        BT=$(dirname "$cached")
        say "[2/4] 复用缓存 build-tools: $BT"
    else
        BT=$CACHE/build-tools
        say "[2/4] 下载 build-tools r35"
        curl -sSL --max-time 300 -o "$CACHE/bt.zip" "$BT_URL" || die "build-tools 下载失败"
        unzip -tq "$CACHE/bt.zip" >/dev/null 2>&1 || die "build-tools 包损坏"
        rm -rf "$CACHE/bt" && mkdir -p "$CACHE/bt"
        unzip -q "$CACHE/bt.zip" -d "$CACHE/bt"
        d8bin=$(find "$CACHE/bt" -type f -name d8 | head -1)
        [ -n "$d8bin" ] || die "build-tools 包里找不到 d8"
        BT=$(dirname "$d8bin")
    fi
else
    say "[2/4] 使用已有 build-tools: $BT"
fi

# ---- aapt2 / zipalign（非 x86-64 走 qemu）----------------------------------
AAPT2=$BT/aapt2
ZIPALIGN=$BT/zipalign
ARCH=$(uname -m)
case "$ARCH" in
    x86_64|amd64)
        say "[3/4] 本机架构 $ARCH，直接使用原生 aapt2 / zipalign"
        ;;
    *)
        say "[3/4] 本机架构 $ARCH，用 qemu 执行 x86-64 的 aapt2 / zipalign"
        if ! need qemu-x86_64; then
            if need apt-get; then
                say "      安装 qemu-user-static 与 amd64 运行库"
                dpkg --add-architecture amd64 >/dev/null 2>&1 || true
                apt-get update -qq >/dev/null 2>&1 || true
                apt-get install -y -qq qemu-user-static libc6:amd64 libstdc++6:amd64 zlib1g:amd64 \
                    >/dev/null 2>&1 || die "依赖安装失败，请手动安装：qemu-user-static libc6:amd64 libstdc++6:amd64 zlib1g:amd64"
            else
                die "缺少 qemu-x86_64，且没有 apt-get；请先安装 qemu-user-static 与 amd64 运行库"
            fi
        fi
        need qemu-x86_64 || die "qemu-x86_64 仍不可用"
        WRAP=$CACHE/wrap
        mkdir -p "$WRAP"
        printf '#!/bin/sh\nexec qemu-x86_64 %s "$@"\n' "$BT/aapt2" > "$WRAP/aapt2"
        printf '#!/bin/sh\nexec qemu-x86_64 %s "$@"\n' "$BT/zipalign" > "$WRAP/zipalign"
        chmod +x "$WRAP/aapt2" "$WRAP/zipalign"
        AAPT2=$WRAP/aapt2
        ZIPALIGN=$WRAP/zipalign
        ;;
esac
"$AAPT2" version >/dev/null 2>&1 || die "aapt2 无法运行：$AAPT2"
"$ZIPALIGN" >/dev/null 2>&1 || true

# ---- 签名 ------------------------------------------------------------------
SIGNING_ENV=${SIGNING_ENV:-}
for c in "$SIGNING_ENV" "$ROOT/signing.env" "$ROOT/local-signing.env" \
         "$HOME/.config/hyperpguard/signing.env" "$HOME/.config/fuckprivacyguard/signing.env"; do
    if [ -n "$c" ] && [ -f "$c" ]; then
        SIGNING_ENV=$c
        break
    fi
done
if [ -z "${SIGNING_ENV:-}" ] || [ ! -f "$SIGNING_ENV" ]; then
    die "找不到签名配置。放一份到 $ROOT/signing.env 或 \$HOME/.config/hyperpguard/signing.env，或用 SIGNING_ENV=... 指定
需要的字段：KEYSTORE= KEY_ALIAS= STORE_PASS= EXPECT_SHA256="
fi
say "[4/4] 签名配置：$SIGNING_ENV"
set -a
. "$SIGNING_ENV"
set +a
[ -n "${KEYSTORE:-}" ] || die "签名配置缺 KEYSTORE"
[ -f "${KEYSTORE:-}" ] || die "找不到 keystore：$KEYSTORE"
KSPASS=${KS_PASS:-${STORE_PASS:-}}
[ -n "$KSPASS" ] || die "签名配置缺 STORE_PASS"

say "开始构建 ..."
# 与 CI 一致：结构自查（--strict）、隐私扫描、纯函数断言都跑一遍；
# 着急出包可 SKIP_CHECKS=1 跳过。
if [ "${SKIP_CHECKS:-0}" != "1" ]; then
    say "自查：check_structure --strict"
    sh scripts/check_structure.sh --strict
    say "自查：check_no_private"
    sh scripts/check_no_private.sh
    say "自查：run-pure-tests"
    sh scripts/run-pure-tests.sh | tail -3
fi
ANDROID_JAR=$AJ \
D8=$BT/d8 AAPT2=$AAPT2 ZIPALIGN=$ZIPALIGN APKSIGNER=$BT/apksigner \
KEYSTORE="$KEYSTORE" KS_PASS="$KSPASS" KEY_PASS="${KEY_PASS:-$KSPASS}" KEY_ALIAS="${KEY_ALIAS:-hyperpguard}" \
    sh build.sh

VER=$("$AAPT2" dump badging HyperPGuard.apk 2>/dev/null \
    | sed -n "s/.*versionName='\([^']*\)'.*/\1/p" | head -1)
CODE=$("$AAPT2" dump badging HyperPGuard.apk 2>/dev/null \
    | sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p" | head -1)
say ""
say "构建完成：$ROOT/HyperPGuard.apk（$VER / vc$CODE）"
if [ -n "${OUT_DIR:-}" ]; then
    [ -d "$OUT_DIR" ] || die "OUT_DIR 不存在：$OUT_DIR"
    DEST=$OUT_DIR/HyperPGuard-$VER-fork.apk
    cp -f HyperPGuard.apk "$DEST"
    say "已复制：$DEST"
fi
