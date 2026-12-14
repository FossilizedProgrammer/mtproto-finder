# MTProto Proxy Finder

[فارسی](README.fa.md) · [Русский](README.ru.md) · [中文](README.zh-CN.md) · [Español](README.es.md)

Android app that finds working Telegram MTProto proxies from public channels, tests them for real, and gives you the fastest ones.

It scrapes proxy links from Telegram channel web-preview pages, then tests each proxy over MTProto (connect + ping). Working proxies are kept and sorted by speed. There are no search settings to tune — the app picks sensible defaults from your device and connection, so a slow phone or slow link still finishes quickly instead of spinning forever.

## Features

- Finds MTProto proxies from public Telegram channels (default: ProxyMTProto, darkproxy, webproxy)
- Really tests every proxy over MTProto, then shows the fastest working ones
- Checks a single proxy link manually
- Parses pasted proxy links in bulk
- Copy, share, or open a proxy with one tap
- If direct access to Telegram fails, the app tells you that you need a proxy or VPN to reach it
- Interface in English, Persian, Russian, Chinese, and Spanish

## Download

Get the latest release APK from the [Releases page](https://github.com/FossilizedProgrammer/mtproto-finder/releases). Three builds are published for each version:

- `arm64-v8a` — for 64-bit ARM phones (most modern phones)
- `armeabi-v7a` — for 32-bit ARM phones
- `universal` — contains both ARM architectures

Install the APK that matches your phone, or use `universal` if you are not sure.

## How it works

The finder core is written in Go (`finderlib/`, using gomobile) and shared with the Android UI (Kotlin). It:

1. Fetches the web-preview pages of the chosen channels and extracts proxy candidates.
2. Tests each candidate over MTProto (DNS/DC resolution + ping) with a timeout chosen automatically.
3. Keeps the working proxies and reports the fastest few, with live progress shown in the app.

## Build from source

GitHub Actions builds everything on each `v*` tag: it compiles `finderlib.aar` from the Go sources with gomobile, then builds signed release APKs for `armeabi-v7a`, `arm64-v8a`, and `universal`, and publishes them as a GitHub Release.

To build locally, you need Go, JDK 17, and the Android SDK with NDK 27.2.12479018:

```bash
cd finderlib
go tool gomobile bind -target=android/arm,android/arm64 -androidapi 21 -o ../app/libs/finderlib.aar .
cd ..
./build-release.sh          # all three variants into ./dist/
./build-release.sh arm64-v8a  # only one variant
```

Release signing uses `keystore/release.jks` + `keystore.properties` (created by `build-release.sh` on first run if missing). These files are never committed; CI signs with GitHub secrets instead.

## License

Personal-use project. No license file yet — all rights reserved unless stated otherwise.
