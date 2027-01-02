# Build TinyASR staticlib (aarch64) and place it where CMake expects it.
# Source: libs/tinyasr-kmp/tinyasr (local clone, not in git) or pass -SourceDir.
# Records the exact TinyASR commit in cpp/prebuilt/tinyasr-commit.txt (not in git).
param(
    [string]$SourceDir = "$PSScriptRoot\..\libs\tinyasr-kmp\ref\tinyasr",
    [string]$NdkDir = "E:\SDK\ndk\27.2.12479018"
)
$ErrorActionPreference = "Stop"
$root = Resolve-Path "$PSScriptRoot\.."
$tb = "$NdkDir\toolchains\llvm\prebuilt\windows-x86_64\bin"
$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = "$tb\aarch64-linux-android26-clang.cmd"
$env:CC_aarch64_linux_android = "$tb\aarch64-linux-android26-clang.cmd"
$env:AR_aarch64_linux_android = "$tb\llvm-ar.exe"

cargo build --release --features c-api --target aarch64-linux-android --manifest-path "$SourceDir\Cargo.toml"
if ($LASTEXITCODE -ne 0) { throw "cargo build failed" }

$cpp = "$root\libs\tinyasr-kmp\src\androidMain\cpp"
New-Item -ItemType Directory -Force "$cpp\include", "$cpp\prebuilt\arm64-v8a" | Out-Null
Copy-Item "$SourceDir\include\tinyasr.h" "$cpp\include\tinyasr.h" -Force
Copy-Item "$SourceDir\target\aarch64-linux-android\release\libtinyasr.a" "$cpp\prebuilt\arm64-v8a\libtinyasr.a" -Force
git -C $SourceDir rev-parse HEAD | Set-Content "$cpp\prebuilt\tinyasr-commit.txt"
Write-Host "TinyASR staticlib ready: $cpp\prebuilt\arm64-v8a\libtinyasr.a"
