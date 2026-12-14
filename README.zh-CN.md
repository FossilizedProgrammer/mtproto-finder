# MTProto Proxy Finder

[English](README.md) · [فارسی](README.fa.md) · [Русский](README.ru.md) · [Español](README.es.md)

一款 Android 应用，从公开 Telegram 频道中查找可用的 MTProto 代理，真实测试它们，并给出最快的几个。

它从 Telegram 频道网页预览页面抓取代理链接，然后通过 MTProto（连接 + ping）真实测试每个代理。可用的代理会被保留，并按速度排序。没有任何可调的搜索设置——应用会根据你的设备和网络自动选择合适的默认值，所以慢手机或慢网络也能快速完成，不会一直转圈。

## 功能

- 从公开 Telegram 频道查找 MTProto 代理（默认：ProxyMTProto、darkproxy、webproxy）
- 通过 MTProto 真实测试每个代理，并显示最快的可用代理
- 手动测试单个代理链接
- 批量解析粘贴的代理链接
- 一键复制、分享或打开代理
- 如果直连 Telegram 失败，应用会提示你需要代理或 VPN 才能访问
- 界面支持英语、波斯语、俄语、中文和西班牙语

## 下载

从[发布页面](https://github.com/FossilizedProgrammer/mtproto-finder/releases)获取最新版本的 APK。每个版本会发布三个构建：

- `arm64-v8a`——适用于 64 位 ARM 手机（大多数现代手机）
- `armeabi-v7a`——适用于 32 位 ARM 手机
- `universal`——同时包含两种 ARM 架构

请安装与你的手机匹配的版本；如果不确定，可以使用 `universal`。

## 工作原理

查找核心使用 Go 编写（`finderlib/`，通过 gomobile），并与 Android 界面（Kotlin）共享。它的工作步骤是：

1. 获取所选频道的网页预览页面，并提取代理候选项。
2. 通过 MTProto（解析 + ping）测试每个候选项，超时时间自动选择。
3. 保留可用的代理，并报告最快的几个；进度会在应用中实时显示。

## 从源码构建

每个 `v*` 标签都会触发 GitHub Actions 构建全部内容：先用 gomobile 从 Go 源码编译 `finderlib.aar`，再为 `armeabi-v7a`、`arm64-v8a` 和 `universal` 构建已签名的发布 APK，并作为 GitHub Release 发布。

本地构建需要 Go、JDK 17 以及带 NDK 27.2.12479018 的 Android SDK：

```bash
cd finderlib
go tool gomobile bind -target=android/arm,android/arm64 -androidapi 21 -o ../app/libs/finderlib.aar .
cd ..
./build-release.sh          # 三个版本全部构建到 ./dist/
./build-release.sh arm64-v8a  # 只构建一个版本
```

发布签名使用 `keystore/release.jks` 和 `keystore.properties`（如果不存在，`build-release.sh` 会在首次运行时创建）。这些文件从不提交到仓库；在 CI 中改用 GitHub Secrets 签名。

## 许可

个人使用项目。尚无单独的许可证文件；除非另有说明，否则保留全部权利。
