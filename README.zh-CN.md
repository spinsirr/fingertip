<div align="center">
  <img src="desktop/plugin/assets/icon.svg" width="84" height="84" alt="">
  <h1>Fingertip</h1>
  <p><strong>用电脑上的 AI 助手操作你的 Android 手机</strong></p>
  <p>Android 11+ · Tailscale · MCP · MIT</p>
  <p><a href="README.md">English</a> · <a href="#快速开始">快速开始</a> · <a href="PRIVACY.md">隐私说明</a> · <a href="TERMS.md">使用条款</a></p>
</div>

> 「打开我的测试应用，滚动到设置页底部，告诉我哪些选项是灰色的。不要修改设置。」

Fingertip 让支持 MCP 的 AI 助手直接操作 Android 真机。你可以在手机上关闭对指定应用的访问。助手可以打开允许访问的应用、读取可见文字、点击、滚动和输入。无需开启 USB 调试。

**工具直接运行在 Android 手机上。** CLI 通过 Tailscale 调用 `/rpc`，MCP 客户端通过 `/mcp` 访问同一套工具。两种入口共用配对记录和应用权限。需要 stdio 时，可使用[桌面转发程序](desktop/README.md)。无需安装 Mac 后台服务。当前测试版从源码构建，尚未在 OpenAI 插件目录上架。

## 手机上能控制什么

| 手机状态 | 助手的权限 |
| --- | --- |
| 已解锁，应用已授权 | 可以读取和操作当前应用。识别到发送、删除等操作时，需要你在手机上确认。 |
| 已解锁，应用未授权 | 只能看到访问受限的提示，读不到应用内容。 |
| 已锁屏 | 可以读取时间、电量（如有）和屏幕参数。可单独开启已授权应用的可见通知预览。无法操作或截图。 |
| 请求截图 | Android 14 及以上支持。预览首张截图并授权后，本次连接可继续截取已允许应用的画面，无需逐张确认。敏感界面仍无法截图。 |

Fingertip 在手机上用纯黑色矩形遮住可编辑的输入框，包括空输入框。Fingertip 在显示预览、缩放或发送截图前完成遮挡。截图的其他区域仍可能显示隐私信息。

Fingertip 默认允许访问所有普通应用，包括新安装的应用。Fingertip 和 Android 设置的普通页面也可访问。受保护的应用和你已关闭访问的应用仍无法访问。新连接会沿用这些设置。敏感信息过滤可能有遗漏，请勿开放敏感应用。助手可能将屏幕文字和截图发送给模型服务商。详见[数据保存与删除说明](PRIVACY.md)。

## 快速开始

准备一部 Android 11 或更新版本的测试手机和一台可信电脑，两端都安装 Tailscale。源码构建需要 JDK 21 和 Android SDK Platform 37。

### 1. 构建并安装

```sh
git clone https://github.com/spinsirr/fingertip.git
cd fingertip/android
./gradlew :app:assembleDebug
```

将 `app/build/outputs/apk/debug/app-debug.apk` 传到手机安装。目前 APK 使用开发签名，release 构建也是如此。遇到签名不一致时，请先核对已安装的版本。卸载会清除应用数据。

### 2. 配对电脑

1. 手机和电脑加入同一个 Tailscale 网络，开启 MagicDNS。电脑安装 Node.js 20.19 以上版本和 Tailscale 命令行工具。
2. 为 Fingertip 开启 Android 无障碍服务。连接前，打开 **⋮ → 应用访问权限**，关闭对敏感应用的访问。
3. 在仓库根目录运行一次 `npm ci --prefix desktop`。在手机上点 **Direct MCP → Pair a computer**，保持弹窗打开。
4. 在自己电脑的终端运行 `node desktop/plugin/cli.mjs pair`（已安装命令时可用 `fingertip pair`）。选择在线 Android 设备，多台时点 **Show phone address** 核对地址，输入六位配对码。配对码两分钟有效，最多尝试三次。不要把配对码发给助手。
5. 只用 CLI 可以跳过这一步。给 MCP 客户端添加 stdio 服务，命令为 `node`，唯一参数为 `desktop/plugin/stdio.mjs` 的绝对路径。使用插件时已包含此配置。重启客户端。

自动发现只看 Tailscale 标记为在线的 Android 设备。没有列出时可以手动输入手机地址。使用原生 HTTP 客户端时，可改用[一小时手动授权](desktop/README.md#manual-access)。

### 3. 先试一次只读任务

配好后可以直接从终端用 JSON-RPC 检查连接和读取界面。CLI 0.4 需要 Android 端 1.2 或更高版本。

```sh
node desktop/plugin/cli.mjs tools
node desktop/plugin/cli.mjs status
node desktop/plugin/cli.mjs tree
node desktop/plugin/cli.mjs release
```

已安装 CLI 时可以用 [`fingertip tree`](desktop/README.md#direct-cli-calls) 读取界面。切换到 MCP 时，用 `fingertip release` 交还控制权，或等待 30 秒。保持手机解锁，对助手说

> 「我给 Fingertip 开放了哪些应用？只列出名称，不要打开。」

暂停后不能读取或操作屏幕。配对访问开启时，电脑能自动续期一小时令牌。**Stop paired access** 会使现有令牌失效，保留配对记录。再次使用时点 **Start paired access**，重启客户端即可。用 **Revoke this computer** 单独移除电脑。

配对访问期间断网时，让 Fingertip 留在后台即可。手机恢复原来的 Tailscale 网络和地址后，Fingertip 会自动重连。等待期间，你仍可点**关闭配对访问**来取消重连。一小时的手动访问不会自动重启。

## 从旧版迁移

旧版的本机地址、扫码配对和桌面插件包均不再适用。请按[迁移指南](desktop/README.md#upgrading)停用旧 Mac 服务，更新客户端连接。开启直连前，请检查已有应用授权。Android 休眠和 VPN 路由可能影响连接，仍需真机验证。

## 开发与测试

在仓库根目录运行以下命令。可选的桌面转发程序使用 Node.js 20.19+，打包需要 Python 3。

```sh
(cd android && ./gradlew testDebugUnitTest assembleDebug)
npm ci --prefix desktop
node --test desktop/*.test.mjs
python3 desktop/build.py
```

[连接参数与限制](PROTOCOL.md) · [MIT 许可](LICENSE) · [提交问题](https://github.com/spinsirr/fingertip/issues)

请勿在公开报告中附带配对码、私钥、令牌、截图、日志或个人设备信息。
