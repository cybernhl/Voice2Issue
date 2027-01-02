# Build TinyASR staticlib and JNI dynamic library (tinyasr_jni.dll) for Desktop Windows
param(
    [string]$SourceDir = "$PSScriptRoot\..\libs\tinyasr-kmp\ref\tinyasr"
)
$ErrorActionPreference = "Stop"
$root = Resolve-Path "$PSScriptRoot\.."
if (-not (Test-Path "$SourceDir\Cargo.toml")) {
    throw "TinyASR source not found at $SourceDir (clone https://github.com/dkaraush/tinyasr to libs/tinyasr-kmp/tinyasr or pass -SourceDir)"
}

Write-Host "1. Building TinyASR staticlib with cargo..."
cargo build --release --features c-api --manifest-path "$SourceDir\Cargo.toml"
if ($LASTEXITCODE -ne 0) { throw "cargo build failed" }

$nativeDir = "$root\native"
$userNativeDir = "$env:USERPROFILE\.voice2issue\native"
New-Item -ItemType Directory -Force $nativeDir, $userNativeDir | Out-Null

if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\include\jni.h")) {
    $jdkInclude = "$env:JAVA_HOME\include"
} else {
    $jdkIncludeFile = Get-ChildItem -Path "$env:USERPROFILE\.gradle\jdks" -Filter "jni.h" -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $jdkIncludeFile) {
        throw "JDK jni.h not found (set JAVA_HOME or install a JDK via Gradle)"
    }
    $jdkInclude = $jdkIncludeFile.Directory.FullName
}
$jdkWin32 = Join-Path $jdkInclude "win32"

Write-Host "2. Compiling tinyasr_jni.dll with g++..."
$cppSrc = "$root\libs\tinyasr-kmp\src\androidMain\cpp\tinyasr_jni.cpp"
$cppInc = "$root\libs\tinyasr-kmp\ref\tinyasr\include"
$staticLib = "$SourceDir\target\release\libtinyasr.a"
$dllOut = "$nativeDir\tinyasr_jni.dll"

g++ -shared -O3 -std=c++17 -I"$jdkInclude" -I"$jdkWin32" -I"$cppInc" "$cppSrc" "$staticLib" -o "$dllOut" -luserenv -lws2_32 -lntdll -lbcrypt
if ($LASTEXITCODE -ne 0) { throw "g++ compilation failed" }

Copy-Item $dllOut "$userNativeDir\tinyasr_jni.dll" -Force
Write-Host "Success! tinyasr_jni.dll created at: $dllOut and $userNativeDir\tinyasr_jni.dll"
