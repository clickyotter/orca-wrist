# Orca Wrist

面向小米 Watch 5 国行蓝牙版的非官方实验项目。目标是在手表关闭 Wi-Fi 时，经 Android 手机上的独立伴侣应用访问 Orca。保留官方 Orca，不读取它的数据，不共享它的配对信息。

**当前版本 `0.1.0-probe` 仅测试蓝牙双向通信。** 两个 APK 都不申请网络权限。尚未接入 Orca Relay、Mac 或真实会话，未验证国行手表能否安装、授权或在手机锁屏后稳定使用。

```text
本版：手表 Orca Wrist ⇄ BLE GATT ⇄ 手机 Orca Wrist Bridge
后续：手机 Bridge ⇄ 手机公网 ⇄ 官方 Orca Relay ⇄ Mac 上的 Orca
```

## 真机测试

前提：两台设备都要能通过允许的安装或开发测试渠道运行 APK，并提供相应的 Android 蓝牙接口。手表商店能安装应用不代表能安装本地调试包。若没有测试入口，请先停在安装这一步，不要解除系统配对、刷机或关闭系统保护。

1. 在手机安装 `phone-debug.apk`，在手表安装 `watch-debug.apk`。打开双方蓝牙，关闭手表 Wi-Fi，保持原有小米运动健康连接。附近只运行一台测试手机。
2. 在手机打开 **Orca Wrist Bridge**，点击「启动蓝牙测试」，允许附近设备权限。看到「蓝牙广播中，等待手表请求」后再继续。
3. 在手表打开 **Orca Wrist**，点击「开始测试」。允许蓝牙扫描与连接。每轮最长 20 秒。两端六位码相同且手机应答次数增加一次，才算这轮通过。手机显示的是已发出应答，不代表手表收到。
4. 分别锁屏手机 5 分钟和 30 分钟，期间不解锁、不重开应用。到点后从手表发起新请求，再解锁核对手机上的应答时间、次数与对照码。短暂关闭再开启**手表**蓝牙，恢复后再测一次。记录原有运动健康连接是否受影响。
5. 在手机应用或常驻通知里点「停止蓝牙测试」。手表再试应失败，不能使用旧码。若关闭手机蓝牙或系统结束进程，须手动重新启动测试。

报告时只需说明安装是否成功、出错阶段、前台及锁屏结果、能否重连。不要公开真实配对链接、设备标识、会话内容或凭据。

## 隐私和权限

- 测试只发送随机请求和六位对照码。对照码**不是身份认证**。手表选择首个匹配服务的设备，附近其他设备也可能响应或向手机发起探测。只在受控环境测试，用完停止广播。
- 手机申请蓝牙广播、连接和连接设备前台服务权限。Android 13 及以上会询问通知权限；拒绝后仍可在应用内停止。应答统计只保留在进程内，重新启动测试时清空。
- 手表仅在前台手动扫描。Android 11 及以下需要定位权限并开启系统定位才能测试扫描。应用不请求位置数据。离开测试页会取消本轮连接。
- 手机包名 `io.github.clickyotter.orcawrist.bridge`，手表包名 `io.github.clickyotter.orcawrist`。均为调试包，不是商店发行包，不包含原生 `.so`。没有针对特定 ABI 打包，不代表任何指定固件已兼容。

## 构建与验证

需要 JDK 17 或 21、Android SDK Platform 35、Build Tools 35.0.0 和 Platform Tools。设置 `ANDROID_HOME` 或用本地 `local.properties` 指定 SDK。首次运行需要联网下载 Gradle、测试依赖和 Robolectric 的 Android 镜像。

```sh
./gradlew coverage :phone:lintDebug :watch:lintDebug :phone:assembleDebug :watch:assembleDebug
```

| 输出 | 路径 |
| --- | --- |
| 手机 | `phone/build/outputs/apk/debug/phone-debug.apk` |
| 手表 | `watch/build/outputs/apk/debug/watch-debug.apk` |
| JaCoCo 汇总 | `build/reports/jacoco/coverage/html/index.html` |

`protocol` 提供帧校验与单连接应答去重。手表发 16 字节请求，手机回 20 字节响应，双方根据 15 字节随机值匹配本轮请求。`watch` 实现扫描、连接、写入和主动读取，`phone` 实现手动启停的前台 GATT 服务。测试使用 JUnit、Robolectric 与模拟蓝牙栈，覆盖两个应用的主流程、过期回调、重连、权限变化和协议错误。推进模拟时钟不等于验证真机休眠或系统节电策略。

## 后续边界

通过真机测试后，先验证表机绑定、认证加密与撤销，再让手机独立配对 Mac。先核实实际使用 Relay 的只读请求，再验证一次性会话的回复和回执。不能用手机收包代替 Mac 确认，回执未知不自动重发。不会把当前未认证的探测通道用于真实数据。

参考 [Orca 移动端源码](https://github.com/stablyai/orca/tree/6da7ce58c1a07a0b6b65ea38e04ed086bf46fa68/mobile) 与 [官方移动端说明](https://orca.dev/docs/mobile)。本版未复制上游应用代码、商标图形或服务配置，不隶属于 Orca 或小米。Gradle Wrapper 的许可及声明见 `gradle/wrapper/`。
