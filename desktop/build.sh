#!/bin/sh
# Build MuseHub.exe (Windows x64) dari Linux/WSL memakai zig cc (MinGW).
# Unduh zig: https://ziglang.org/download/  lalu ZIG=/path/zig ./build.sh
set -e
cd "$(dirname "$0")"
ZIG="${ZIG:-zig}"
WV2_VERSION="1.0.2903.40"
if [ ! -f third-party/webview2/build/native/include/WebView2.h ]; then
  mkdir -p third-party
  curl -sL -o third-party/webview2.zip "https://www.nuget.org/api/v2/package/Microsoft.Web.WebView2/$WV2_VERSION"
  (cd third-party && mkdir -p webview2 && cd webview2 && unzip -q -o ../webview2.zip)
fi
python3 gen_loader.py third-party/webview2/build/native/x64/WebView2Loader.dll loader_dll.h
"$ZIG" rc /fo musehub_res.res musehub.rc
"$ZIG" c++ -target x86_64-windows-gnu -O2 -s -std=c++17 \
  -Iinclude -Ithird-party/webview2/build/native/include \
  main.cpp musehub_res.res \
  -o MuseHub.exe -Wl,--subsystem,windows \
  -lole32 -luser32 -lgdi32 -lgdiplus -ladvapi32 -lshell32
echo "OK: MuseHub.exe"
