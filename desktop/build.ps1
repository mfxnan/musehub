# Build MuseHub.exe di Windows. Butuh zig (https://ziglang.org/download/) di PATH.
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
$ver = "1.0.2903.40"
if (-not (Test-Path "third-party/webview2/build/native/include/WebView2.h")) {
  New-Item -ItemType Directory -Force third-party | Out-Null
  Invoke-WebRequest "https://www.nuget.org/api/v2/package/Microsoft.Web.WebView2/$ver" -OutFile third-party/webview2.zip
  Expand-Archive third-party/webview2.zip -DestinationPath third-party/webview2 -Force
}
python gen_loader.py third-party/webview2/build/native/x64/WebView2Loader.dll loader_dll.h
zig rc /fo musehub_res.res musehub.rc
zig c++ -target x86_64-windows-gnu -O2 -s -std=c++17 -Iinclude -Ithird-party/webview2/build/native/include main.cpp musehub_res.res -o MuseHub.exe -Wl,--subsystem,windows -lole32 -luser32 -lgdi32 -lgdiplus -ladvapi32 -lshell32
Write-Host "OK: MuseHub.exe"
