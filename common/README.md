# tinyasr-kmp

Kotlin Multiplatform library: voice-to-issue logic + Telegram TinyASR dictation
(Android / Desktop JVM / iOS stub). This module (`:common` in Voice2Issue) is the
unit that will move to the standalone `tinyasr-kmp` repo and publish via JitPack:
`com.github.cybernhl:tinyasr-kmp:<tag>`.

TinyASR upstream is a git submodule at `ref/tinyasr` (pinned commit; official code
repo dkaraush/tinyasr, models on Hugging Face TelegramMessenger/TinyASR).
Clone with `--recurse-submodules`; update by bumping the pinned commit after CI passes.

Platforms: Android arm64 (verified), Windows x64 desktop (verified 2027-01-02),
Linux/macOS desktop (CI build), iOS (stub, not usable yet).
