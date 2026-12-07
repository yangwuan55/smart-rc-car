# 智能遥控车 · Smart RC Car

小米「智能遥控车」的开源 Android 控制端，用 **Compose + Kotlin + Coroutines** 实现。
只保留真正控制车辆需要的东西：双摇杆驾驶、协议收发、手感整形、程序合成的引擎声与震动，
以及一个不需要硬件就能跑通的演示模式。

<p align="center">
  <img src="docs/screens/drive.png" width="240" alt="驾驶界面" />
  <img src="docs/screens/connected.png" width="240" alt="已连接" />
  <img src="docs/screens/settings.png" width="240" alt="设置界面" />
</p>

<p align="center">
  <img alt="License" src="https://img.shields.io/badge/license-MIT-blue.svg" />
  <img alt="minSdk" src="https://img.shields.io/badge/minSdk-26-3ddc84.svg" />
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.2-7f52ff.svg" />
  <img alt="Compose" src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285f4.svg" />
</p>

---

## 目录

- [设计目标](#设计目标)
- [特性](#特性)
- [BLE 协议速查](#ble-协议速查)
- [技术栈](#技术栈)
- [构建与运行](#构建与运行)
- [代码地图](#代码地图)
- [工程取舍与踩过的坑](#工程取舍与踩过的坑)
- [能力边界](#能力边界)
- [文档](#文档)
- [声明与许可](#声明与许可)

## 设计目标

- **松手即停**：双摇杆，抬手立即回中位，锁屏或掉线也不会让车继续跑。
- **默认值可用**：转向 / 油门行程默认 50 / 50（70% / 90%），转向中位 45（不偏移），
  设置页仍保留完整可调范围。
- **不假装有遥测**：速度、航向只在演示模式由虚拟车模型给出，界面上明确标注。
- **轻量**：release 约 1.3 MB，只申请蓝牙与振动权限，无推送、无统计、无广告。

## 特性

- **双拇指摇杆**：左摇杆转向、右摇杆油门，松手弹回中位；左右手布局可切换
- **20 ms 控制环**：50 Hz 帧率，用协程实现，随 ViewModel 生命周期结束
- **完整协议实现**：握手 `20 01`、读固件 `10 04`、读序列号 `10 05`、辅助刹车 `21 01 xx`、车灯 `00` / `01`、3 字节驾驶帧
- **状态解码**：握手应答 `20 …`、指令接受 `A0 …`、刹车状态 `A1 01 xx`、序列号 `90 05 <ASCII>`、固件版本 `90 04 …`、`FF …` 丢弃；电量走标准 `0x2A19`
- **手感整形**：转向 / 油门 DR 行程、转向中位微调、限速模式、重力感应转向
- **程序合成引擎声**：怠速点火 19 Hz → 全油门 87 Hz，叠加 52 Hz 共振与次倍频，零素材零体积；打火序列 1050 ms（起动机 600 ms / 132 Hz）
- **油门驱动的连续震动**：强度按 `sqrt` 曲线随油门幅值变化，带 0.06 死区，不依赖变化率
- **演示模式**：内置虚拟车，把**真实编码后的帧**再解码回来驱动一个含阻力、转向速率与电量消耗的模型，没有硬件也能验证整条链路
- **横竖屏**：跟随系统 / 竖屏 / 横屏；横屏时遥测与雷达进侧栏，摇杆拿到完整高度
- **无广告、无推送、无统计**，不上传任何数据

## BLE 协议速查

固件只暴露一个厂商私有服务，四个特征完成全部控制：

| 特征 | UUID | 属性 | 用途 |
| --- | --- | --- | --- |
| Char1 | `4fbbffe4-c59c-478d-bb99-d6e06367e344` | write | 命令帧 |
| Char2 | `4fbbffe5-c59c-478d-bb99-d6e06367e344` | notify | 车位状态回传 |
| Char3 | `4fbbffe3-c59c-478d-bb99-d6e06367e344` | write | 3 字节驾驶帧，20 ms 一拍 |
| Char4 | `4fbbffe6-c59c-478d-bb99-d6e06367e344` | write / read | 车灯单字节 |
| Char5 | `00002a19-0000-1000-8000-00805f9b34fb` | notify / read | 标准电量百分比 |

驾驶帧：转向与油门各 `0..2000`，`1000` 为中位，**12 位 + 12 位**压进 3 字节：

```
b0 = (steer >> 4) & 0xFF
b1 = ((steer << 4) & 0xF0) | ((thr >> 8) & 0x0F)
b2 = thr & 0xFF
```

中位帧即 `3E 83 E8`，满左 / 中位为 `00 03 E8`，中位 / 满油门为 `3E 87 D0`。

命令帧（Char1）：

| 帧 | 含义 |
| --- | --- |
| `20 01` | 握手 |
| `10 04` | 读取固件版本 |
| `10 05` | 读取序列号 |
| `21 01 00` / `21 01 01` | 辅助刹车关 / 开 |

状态帧（Char2）：

| 帧 | 含义 |
| --- | --- |
| `20 …` | 握手应答 |
| `A0 …` | 指令已接受 |
| `A1 01 xx` | 辅助刹车状态 |
| `90 05 <ASCII>` | 序列号 |
| `90 04 …` | 固件版本 |
| `FF …` | 填充帧，直接丢弃 |

扫描只接受**名字非空**且以 `AJ` / `AR` / `Dfu` 开头的设备；展示名按第一个 `-` 前的型号前缀映射：
`AJ1-` → Jimny 绿色、`AJ2-` → Jimny 黑色、`AR1-` → Rubicon 黑色。

## 技术栈

| 层 | 选型 |
| --- | --- |
| 语言 | Kotlin 2.2.20（AGP 9 内置 Kotlin 支持，不再单独 apply Kotlin 插件） |
| UI | Jetpack Compose + Material 3，摇杆与雷达均为 Compose 自绘 |
| 架构 | `ViewModel` + `StateFlow` + 单向数据流，不可变 `RcUiState` |
| BLE | 平台 `BluetoothGatt` 封装（`RcBleTransport`），`Mutex` 串行写入 + 背压合并 |
| 持久化 | DataStore Preferences |
| 构建 | AGP 9.5.3 / Gradle 9.9.3 / JDK 21 / compileSdk 37 / minSdk 26 |
| 测试 | JUnit4 单元测试 59 个 + Compose 仪器化测试 9 个 |

## 构建与运行

需要 **JDK 21** 与 **Android SDK 37**。

```bash
git clone https://github.com/yangwuan55/smart-rc-car.git
cd smart-rc-car

echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties

./gradlew :app:testDebugUnitTest          # 59 个单元测试，纯 JVM，无需设备
./gradlew :app:assembleDebug              # 产物在 app/build/outputs/apk/debug/
./gradlew :app:assembleRelease            # R8 压缩，约 1.3 MB
```

仪器化测试需要设备或模拟器。**同时接着真机时务必用 `ANDROID_SERIAL` 限定目标**，
否则测试会同时打到真机上：

```bash
ANDROID_SERIAL=emulator-5556 ./gradlew :app:connectedDebugAndroidTest
```

> [!NOTE]
> release 变体用本地 debug keystore 签名，只为方便侧载，不要用这种方式发布到应用商店。

没有车也能跑通全链路：点首页的 **「演示」**，虚拟车会按真实帧格式收发状态，
推摇杆能看到右下角雷达上的速度与航向变化。雷达数据来自虚拟车物理模型，**不是真车遥测**。

## 代码地图

```
app/src/main/java/dev/ymr/smartrc/
├── protocol/
│   ├── RcGattProfile.kt       GATT 服务与特征 UUID
│   ├── RcFrameEncoder.kt      驾驶帧 / 命令帧的位打包
│   ├── RcFrameDecoder.kt      Char2 通知帧解析
│   ├── RcDeviceFilter.kt      扫描过滤与展示名映射
│   └── AxisShaper.kt          DR / 中位 / 限速 / 重力感应整形
├── ble/
│   ├── RcBleTransport.kt      扫描、连接、服务发现、CCCD 订阅、串行写入
│   └── VirtualRcCar.kt        演示模式的虚拟车
├── audio/
│   ├── EngineSynth.kt         纯函数 PCM 合成（点火脉冲 / 谐波 / 噪声）
│   ├── EngineStart.kt         打火序列（起动机 → 首燃 → 接入怠速）
│   ├── EngineAudio.kt         AudioTrack 流式播放
│   ├── ThrottleModel.kt       油门 → 估计转速的一阶惯性模型
│   ├── HapticCurve.kt         油门 → 震动强度曲线
│   ├── HapticFeedback.kt      震动脉冲驱动（含无振幅马达回退）
│   └── HapticTrigger.kt       急加速 / 拖刹判定
├── data/RcSettingsStore.kt    DataStore 偏好
├── ui/
│   ├── RcViewModel.kt         控制循环、连接状态机、事件归并
│   ├── RcCarApp.kt            路由、权限引导、Snackbar
│   ├── screens/               驾驶页 / 设置页 / 连接弹层
│   └── components/            摇杆、雷达、状态胶囊
└── MainActivity.kt
```

架构分层与数据流见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

## 工程取舍与踩过的坑

- **松手即回中、断连即停**：取消控制循环、停止音频与震动，不再持续写特征。
- **写入串行化**：并发 `writeCharacteristic` 会返回 `false` 并静默丢帧，所以用 `Mutex` 包住，
  临界区内只等 18 ms；慢外设下下一帧覆盖上一帧，摇杆数据本就只有最新值有意义。
- **帧计数不进 `RcUiState`**：50 Hz 改 UI 状态会让 Compose 永不 idle，仪器化测试直接
  `ComposeNotIdleException`。帧计数走独立 `StateFlow` 并限流到 4 Hz。
- **`pointerInput(Unit)` 的闭包**：协程只创建一次，读外部值必须用 `rememberUpdatedState`，
  否则永久捕获旧 lambda（曾导致连接后摇杆完全没反应）。
- **音频必须真的静音**：`idleThenStop()` 开头若再 `setGain(1f)`，断开后仍会响；它现在幂等且只降不升。
- **震动不要用变化率触发**：渐进推杆永远达不到阈值，改为油门幅值驱动。
- **AGP 9** 内置 Kotlin 支持，再 apply `org.jetbrains.kotlin.android` 会直接构建失败。
- 模拟器没有可用 vibrator 服务，**震动强度无法在模拟器验证**，只能验证逻辑与不崩溃。

## 能力边界

这个协议是**只写不回传**的：车只回握手、指令接受、刹车状态、固件版本、序列号和电量，
不上报速度、位置、碰撞或圈速。因此：

- 不实现碰撞检测、圈速计时、位置轨迹——没有数据源，做不到就是做不到；
- 演示模式的雷达是本地物理模型的输出，仅用于验证编码 → 解码链路，不代表实车状态；
- 固件升级（Nordic DFU）未实现：需要厂商签名固件包，只保留了固件版本读取。

## 文档

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — 分层、数据流与关键设计决定
- [AGENTS.md](AGENTS.md) — 开发约定与协议事实备忘

## 声明与许可

本项目仅用于**个人设备的互操作与学习**，不含任何第三方应用的资源文件、签名或商标素材。
「智能遥控车」「小米」等名称归其权利人所有，本项目与其无隶属关系。

代码以 [MIT License](LICENSE) 开源。