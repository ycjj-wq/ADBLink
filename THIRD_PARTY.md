# 第三方开源组件与许可说明

ADBLink 基于易控（Easycontrol）的源码开发，项目采用 [GPLv3](LICENSE)。以下列出代码来源、功能参考和依赖。2.0.0 重新设计了设备导航、投屏控制和工具界面，保留既有的 ADB 实现、投屏链路、设备配置及相应许可声明。

> 自 ADBLink 1.7.4 起，服务端基于 [scrcpy v5.2](https://github.com/Genymobile/scrcpy/tree/v5.2/server) 源码，客户端使用对应的媒体流和控制消息协议。服务端保留本项目的摄像头自动方向、应用名称查询和定位工具，扩展了普通镜像的分辨率调整和清理逻辑。2.1.0 在内置服务端增加会话内编码参数切换和关键帧请求，对应控制消息为 128 和 129。构建沿用 Android SDK 36，Android 17 的 API 级别常量使用数值 37。详见 [Apache License 2.0](third_party/scrcpy/LICENSE)。

| 项目 | 用途 | 许可协议 | 来源 |
| --- | --- | --- | --- |
| Easycontrol（鸣之弦 / mingzhixian 与贡献者） | 客户端代码基础，含设备管理、连接和窗口控制 | GPL-3.0 | https://github.com/mingzhixian/Easycontrol |
| TelemetryCleaner（Eynnzerr） | 预装组件包名清单与用户空间状态核验方法参考，基于 c057ec1 | MIT | https://github.com/Eynnzerr/TelemetryCleaner/tree/c057ec15de7626c2913a57e571efd32ca1feffce |
| Scrcpy | 投屏服务端和控制协议 | Apache-2.0 | https://github.com/Genymobile/scrcpy |
| Android Open Source Project | Android 16 虚拟摄像头 AIDL 接口定义 | [Apache-2.0](third_party/scrcpy/LICENSE) | [frameworks/av](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/android16-release/services/camera/virtualcamera/aidl/android/companion/virtualcamera/) |
| adblib（Cameron Gutman 原作，tananaev 维护） | ADB 协议通信代码参考/借鉴 | BSD-3-Clause | https://github.com/tananaev/adblib |
| dadb（mobile-dev-inc） | ADB 通信代码参考/借鉴 | Apache-2.0 | https://github.com/mobile-dev-inc/dadb |
| flashbot（wuxudong）中的 adblib/UsbChannel 实现 | USB 通道实现参考 | BSD-3-Clause | https://github.com/wuxudong/flashbot |
| libadb-android（MuntashirAkon） | 无线调试配对协议（TLS + SPAKE2 + PeerInfo）实现参考 | GPL-3.0-or-later 或 Apache-2.0 | https://github.com/MuntashirAkon/libadb-android |
| spake2-java（MuntashirAkon） | SPAKE2 原生实现（无线配对密码学，Gradle 依赖） | LGPL-3.0（许可文本见 `third_party/spake2-java/LICENSE`） | https://github.com/MuntashirAkon/spake2-java |
| conscrypt-android（Google） | 无线调试配对/STLS 所需 TLS 1.3 与密钥导出 | Apache-2.0 | https://github.com/google/conscrypt |
| ZXing Core（Google） | 无线调试配对和远程扫码（Gradle 依赖） | Apache-2.0 | https://github.com/zxing/zxing |
| skyadb（sky22333） | 应用管理/APK 安装导出/文件/截图/日志/遥控器/诊断等功能的能力迁移参考 | GPL-3.0 | https://github.com/sky22333/skyadb |
| fastboot-java（RohitVerma882） | USB OTG Fastboot 协议/实现参考 | Apache-2.0 | https://repo.maven.apache.org/maven2/io/github/rohitverma882/fastboot-java/ |

## 随附文件

- 源码保留相关说明，包括 easycontrol/app/src/main/java/com/adblink/app/adb 下的 ADB 和 USB 实现。
- 设置中的「开源许可与来源」可离线查看本表、项目 LICENSE 和 third_party 下的许可文件。
- adblib、flashbot、dadb、libadb-android、ZXing、Conscrypt、skyadb 的声明来自上表对应仓库的 LICENSE、LICENSE.txt 或 COPYING。libadb-android 的 COPYING 列出可选协议。Fastboot 使用自有 USB 通道，未打包 fastboot-java。
- 本仓库从 ADBLink 2.6.4 的源码快照开始。原项目的历史可在上表的 Easycontrol 仓库查阅。服务端修改见本页开头说明。
