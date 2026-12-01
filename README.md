# HUAWEI FreeClip 增强

自用 LSPosed 模块（Pixel 9 Pro XL / Android 15），为华为 FreeClip 一代提供电量卡片弹窗与 AirPods 式通知播报。

- 包名：`com.huawei.freeclip.popup`
- 版本：`6.1`（versionCode 32）
- 最低系统：Android 9（API 28），编译 / 目标 API 35
- 语言：Kotlin，无第三方运行时依赖（仅 `compileOnly` 的 Xposed API）

## 版本与下载

| 项目 | 值 |
|---|---|
| 当前版本 | **6.1** |
| versionCode | 32 |
| 安装包 | [`release/HUAWEI-FreeClip-Plus-v6.1.apk`](release/HUAWEI-FreeClip-Plus-v6.1.apk) · [Release 下载](https://github.com/4346756/FreeClip-plus/releases/latest) |
| SHA-256 | 见 [`VERSION`](VERSION) / [`release/SHA256.txt`](release/SHA256.txt) |

## 功能

### 1. 电量卡片弹窗
- 耳机连接 / 放入充电盒时，屏幕底部弹出电量卡片（左耳、右耳、充电盒）。
- 通过 RFCOMM/SPP 读取电量，失败时回退到系统广播缓存。
- 常驻宿主窗口只增删子视图，避免闪屏；窗口仅卡片大小，空闲时不可触摸。

### 2. 电量语音
- 连接 / 入盒时可朗读电量，语速、音量增强、TTS 引擎可调。
- 音量增强只抬高、不压低用户音量，播完恢复。

### 3. 通知播报
- 监听系统通知，按「应用名 + 标题 + 正文」组装后朗读。
- 播报条件：总开关、跳过本应用、App 白名单、勿扰时段、屏幕开启时静音（可开关）、仅耳机连接时播报、播报前提示音。
- 文本处理：验证码逐位朗读、长网址不念、`[链接]查看链接` 与表情剔除、按句子截断、`嘉[2条]嘉:1` → `嘉：1`，并支持自定义清洗规则（可写正则）。
- 60 秒内同内容去重。

### 4. 只认指定耳机（防手表误触发）
- 「播报设备」页可勾选允许触发播报的蓝牙设备（按 MAC，名称兜底）。
- 即使不配置，也会自动排除手表 / 手环（按名称关键词 + 仅支持通话的 SCO 声道判定）。
- 耳机断开后立刻停止播报，绝不从扬声器漏出后半句。

### 5. 其它
- 隐藏桌面图标：通过 `activity-alias` 关闭 LAUNCHER 入口，保留 LSPosed 模块页与系统「应用信息」入口。
- 主页提供状态速览与播报诊断（最近通知、判定结果、原始日志）。

## 构建

环境要求：

- JDK 17
- Android SDK（compileSdk 35、build-tools 35.0.0）
- 首次构建需联网下载 Gradle 8.7 与依赖

```bash
# 方式一：环境变量
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleRelease

# 方式二：local.properties
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew assembleRelease
```

产物：`app/build/outputs/apk/release/app-release-unsigned.apk`

签名（仓库不含签名密钥，请使用自己的 keystore）：

```bash
apksigner sign --ks your.jks --ks-key-alias yourAlias \
  --ks-pass pass:****** --key-pass pass:****** \
  app/build/outputs/apk/release/app-release-unsigned.apk
```

> 正式安装前请先 `zipalign -p 4`，再 `apksigner sign`。

## 安装与使用

1. 安装 APK，授予「附近的设备」「通知」「悬浮窗」「通知使用权」权限。
2. 需要隐藏桌面图标时，在 LSPosed 中启用本模块；入口在 LSPosed 模块页右下角「▶」。
3. 通知播报需在系统「通知使用权」中勾选本应用。

## 目录结构

```
app/src/main/java/com/huawei/freeclip/popup/
├── BtConnectReceiver.kt      # 蓝牙连接广播 → 弹窗
├── BtInCaseReceiver.kt       # 蓝牙断开（入盒）广播
├── PopupService.kt           # 前台服务：读电量 + 弹卡片 + 电量语音
├── FloatingCard.kt           # 悬浮电量卡片
├── BatteryParser.kt          # RFCOMM 电量协议解析
├── VoiceAnnouncer.kt         # TTS 播报引擎（队列 / 音量 / 中断）
├── HeadsetState.kt           # 耳机连接判定（唯一判定源）
├── NotifReaderService.kt     # 通知监听与过滤链
├── TextFormatter.kt          # 文本清洗与组装
├── CleanRules.kt             # 自定义清洗规则
├── AppSettings.kt            # 设置项集中管理
├── DiagnosticActivity.kt     # 主页 / 状态 / 诊断
├── NotifSettingsActivity.kt  # 通知播报设置
├── SpeakerDeviceActivity.kt  # 播报设备白名单
├── ContentSettingsActivity.kt# 播报内容设置
├── CleanRulesActivity.kt     # 自定义清洗规则页
├── VoiceSettingsActivity.kt  # 语音与音量
├── WhitelistActivity.kt      # App 白名单
├── DndActivity.kt            # 勿扰时段
├── IconHider.kt              # 隐藏桌面图标
└── HookEntry.kt              # LSPosed 入口（可选）
```

## 说明

- 本项目为个人自用工具，按现状提供，不保证适配所有机型 / 耳机。
- 仓库不包含签名证书、`local.properties` 与构建中间产物；`release/` 仅保留当前版本的正式安装包。
- 通知播报依赖系统「通知使用权」，不同 ROM 的通知字段可能有差异。
