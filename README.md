<div align="center">
  <img src="easycontrol/app/src/main/ic_launcher-playstore.png" width="92" height="92" alt="ADBLink 应用图标">
  <h1>ADBLink</h1>
  <p><strong>用一台 Android 手机或平板，连接和操作另一台 Android 设备。</strong></p>
  <p>无线调试 · USB OTG · scrcpy 投屏 · 应用与文件管理</p>
  <p>
    <a href="https://github.com/ycjj-wq/ADBLink/releases/latest"><strong>下载正式版 APK</strong></a> ·
    <a href="HOW_TO_USE.md">使用手册</a> ·
    <a href="PRIVACY.md">隐私与权限</a> ·
    <a href="https://github.com/ycjj-wq/ADBLink/issues">反馈问题</a>
  </p>
</div>

ADBLink 把 ADB 客户端和 scrcpy 投屏控制集成在 Android 设备上。你可以用平板操控手机，把本机装好的应用推送到另一台设备，或同时查看多台测试机的画面与日志。连接时无需电脑，也无需在被控端手动安装客户端。

## 安装与连接

在**控制端**下载 [Releases](https://github.com/ycjj-wq/ADBLink/releases/latest) 中以 `-arm64.apk` 结尾的文件。正式版面向支持 `arm64-v8a` 的 Android 5.0 及以上设备，包名为 `com.adblink.app`。使用相同签名的旧正式版可以直接覆盖升级。

| 连接方式 | 被控端 | 控制端 |
| --- | --- | --- |
| 无线二维码配对 | Android 11 及以上，打开「开发者选项 → 无线调试 → 使用二维码配对设备」 | 接入同一可信局域网，点「＋ 添加 → 二维码配对」，让被控端扫描屏幕上的二维码 |
| 无线配对码 | 打开「使用配对码配对设备」，查看配对端口和六位配对码 | 选「输入地址」，在无线调试配对卡片中填写配对端口和配对码 |
| USB OTG | 开启 USB 调试，使用数据线连接并核对授权请求 | 选「USB 连接」，允许访问 USB 设备，选中目标设备 |

连接成功后，点设备卡片上的「控制台 → 操控 → 开始投屏」。屏幕上的操作会传给所选设备。每台在线设备都有独立的控制台和投屏设置。

> **配对成功却连不上？** 配对端口只用于建立信任。连接时请使用被控端「无线调试」主页显示的 IP 地址和连接端口。自动发现失败时，可以手动填写这两个值。

## 可以做什么

| 场景 | 操作 |
| --- | --- |
| 投屏与远控 | 全屏、小窗、虚拟触控板、导航和音量键、屏幕旋转、画质切换、截图与录屏 |
| [远程扫码](HOW_TO_USE.md#27-远程扫码) | 本机相机、相册和投屏识码，向对端发送文字或二维码图片。支持实验性镜头转发 |
| 应用管理 | 按应用名或包名搜索，启动、停用、卸载、导出 APK，安装 APK 或 ADBLink 导出的 APKS |
| 文件传输 | 浏览远端目录，多选上传与下载，从系统分享菜单发送文件，重试失败任务 |
| 多设备协作 | 分组管理、批量连接与文件分发，最多同时预览 4 台设备的画面 |
| 开发调试 | 交互式 Shell、命令收藏、Logcat 筛选与导出、应用性能监控、USB OTG Fastboot |
| 设备检查 | 查看电量、温度、内存、存储和连接延迟，按需使用摄像头、录音和定位 |

### 把已安装的应用传到另一台设备

打开「控制台 → 管理 → 应用管理 → 安装 → 推送本机应用」。按名称或包名搜索，核对应用版本、大小和目标设备，再确认安装。ADBLink 会把基础 APK 和已安装的分包一起提交。账号、聊天记录和应用私有数据不会随包迁移。系统签名、处理器架构或分包不兼容时，安装可能失败。

### 检查预装组件

「管理 → 遥测管理」按 19 个已知包名查找候选组件，并显示被控端报告的版本、权限和用户空间状态。**命中包名不能证明正在上传数据。** 受限组件也可以尝试禁用或卸载，系统拒绝时会显示原因。卸载会清除对应用户空间内的组件数据，建议先禁用观察。

## 权限与反馈

只连接你拥有或获准管理的设备。截图、录音、剪贴板和日志可能含有私人信息。开启传统 ADB 5555 后，用完请在「连接」页关闭端口。详见[隐私与权限](PRIVACY.md)。

提交 [Issue](https://github.com/ycjj-wq/ADBLink/issues/new) 时，请注明 ADBLink 版本、两台设备的 Android 版本、连接方式、重现步骤和实际提示。请先遮挡设备地址、序列号、配对码、账号和通知内容，切勿上传密钥或完整的原始日志。

## 从源码构建

准备 JDK 17、Android SDK Platform 34 和 36、Build Tools 34.0.0 和 36.0.0，并设置 `ANDROID_HOME`。项目提供 Gradle Wrapper。请先生成投屏服务端，再单独运行客户端构建，让客户端打包刚生成的服务端。

```sh
git clone https://github.com/ycjj-wq/ADBLink.git
cd ADBLink/easycontrol
./gradlew :server:copyDebug
./gradlew :app:assembleDebug
```

生成的 `app/build/outputs/apk/debug/app-arm64-v8a-debug.apk` 使用独立包名 `com.adblink.app.dev`，可与正式版共存。Windows 下使用 `gradlew.bat`。

<details>
<summary>运行测试和构建未签名的发布包</summary>

在 `easycontrol` 目录执行以下命令。

```sh
./gradlew :server:copyRelease
./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
```

发布构建的产物位于 `app/build/outputs/apk/release/`。仓库不包含正式签名密钥。自行签名的安装包不能覆盖官方签名版本。安装自用构建时建议使用独立包名的调试版。

</details>

## 来源与许可

ADBLink 基于 [Easycontrol](https://github.com/mingzhixian/Easycontrol) 开发，投屏服务端基于 [scrcpy v5.2](https://github.com/Genymobile/scrcpy/tree/v5.2/server)，遥测候选清单参考 [TelemetryCleaner](https://github.com/Eynnzerr/TelemetryCleaner)。感谢各上游项目及贡献者。

项目采用 [GNU GPL v3](LICENSE)。各组件的来源、改动与许可见[第三方说明](THIRD_PARTY.md)和 [third_party](third_party)。也可在应用的「设置 → 开源许可与来源」中离线查看。
