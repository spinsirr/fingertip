<div align="center">
  <img src="mac/plugin/assets/icon.svg" width="84" height="84" alt="">
  <h1>Fingertip</h1>
  <p><strong>用 Mac 上的 AI 助手操作你的 Android 手机</strong></p>
  <p>Android 11+ · macOS · MCP · MIT</p>
  <p><a href="README.md">English</a> · <a href="#快速开始">快速开始</a> · <a href="PRIVACY.md">隐私说明</a> · <a href="TERMS.md">使用条款</a></p>
</div>

> 「打开我的测试应用，滚动到设置页底部，告诉我哪些选项是灰色的。不要修改设置。」

Fingertip 让支持 MCP 的 AI 助手直接操作 Android 真机。你在手机上选择允许访问的应用，助手就能打开这些应用、读取可见文字、点击、滚动和输入。无需开启 USB 调试。

**当前版本需要从源码构建。** 安装向导支持配置 Claude Code、Codex 和 Cursor。[桌面插件](mac/README.md#desktop-plugin)目前供本地测试，尚未在 OpenAI 插件目录上架。

## 手机上能控制什么

| 手机状态 | 助手的权限 |
| --- | --- |
| 已解锁，应用已授权 | 可以读取和操作当前应用。识别到发送、删除等操作时，需要你在手机上确认。 |
| 已解锁，应用未授权 | 只能看到访问受限的提示，读不到应用内容。 |
| 已锁屏 | 可以读取时间、电量（如有）和屏幕参数。可单独开启已授权应用的可见通知预览。无法操作或截图。 |
| 请求截图 | Android 14 及以上支持。每张图都要你在手机上预览并同意。含可编辑字段的界面不能截图。 |

所有应用默认关闭授权。授权对所有已配对的电脑生效。敏感信息过滤可能有遗漏，请勿开放敏感应用。助手可能将屏幕文字和你批准的截图发送给模型服务商。详见[数据保存与删除说明](PRIVACY.md)。

## 快速开始

准备一台装有 [Bun](https://bun.sh/) 1.2 及以上版本、JDK 21 和 Android SDK Platform 37 的 Mac，以及一部 Android 11 或更新版本的手机。把两台设备连入同一个 [Tailscale](https://tailscale.com/) 网络，并开启 MagicDNS。

### 1. 在 Mac 上构建应用并启动安装向导

```sh
git clone https://github.com/spinsirr/fingertip.git
cd fingertip
(cd android && ./gradlew :app:assembleDebug)
cd mac
bun install --frozen-lockfile
bun run src/index.ts setup
```

向导会在 Mac 上安装后台服务。目前 APK 使用开发签名，release 构建也是如此。遇到签名不一致时，请先核对已安装的版本。卸载会清除应用数据。

### 2. 用手机配对

1. 用手机相机扫描第一个二维码，下载刚构建的 APK。
2. 安装 Fingertip，阅读隐私说明，开启 Android 无障碍服务。
3. **在 Fingertip 内**扫描第二个二维码完成配对。两个二维码都不要发到聊天里。
4. 在 **App access** 里只开启一个不含敏感数据的测试应用，然后回到终端选择要连接的客户端。

### 3. 先试一次只读任务

保持手机解锁，对助手说

> 「我给 Fingertip 开放了哪些应用？只列出名称，不要打开。」

列表为空时，检查 **App access**。如果找不到手机，在 `mac/` 目录运行 `bun run src/index.ts doctor`。随时可以在手机上暂停控制。应用进程重启后暂停状态会重置，要持续停用，请关闭 Fingertip 的无障碍服务。

## 连接方式

```text
Mac     MCP 客户端或桌面插件
                    │  本机访问 · 127.0.0.1:8766/mcp
        Fingertip MCP 服务
                    ▲  私有 WebSocket · Tailscale · 端口 8765
Android Fingertip 应用和无障碍服务
```

手机主动连接 Mac。Fingertip 不提供云端中转，也不运行 AI 模型。一台 Mac 可以配对多部手机，每部手机同一时间只接受一个控制方的操作。

[客户端配置与排错](mac/README.md) · [通信协议](PROTOCOL.md) · [MIT 许可](LICENSE)

## 开发与测试

在仓库根目录运行以下命令。

```sh
(cd mac && bun install --frozen-lockfile && bun test && bun run typecheck)
(cd android && ./gradlew testDebugUnitTest assembleDebug)
```

遇到问题可[提交 Issue](https://github.com/spinsirr/fingertip/issues)。请勿公开配对码、截图、日志或个人设备信息。
