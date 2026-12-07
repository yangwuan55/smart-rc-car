# smart-rc-car

小米「智能遥控车」的现代 Android 控制端。Compose + Kotlin + Coroutines，
兼容车辆使用的私有 BLE 协议。

架构见 `docs/ARCHITECTURE.md`。

## 硬约束

- **验证一律在模拟器进行**（`emulator-5556`），全部通过后才装真机。
  跑仪器化测试必须限定设备，否则会同时打到真机：
  ```bash
  ANDROID_SERIAL=emulator-5556 ./gradlew :app:connectedDebugAndroidTest
  ```
- 应用 ID 固定 `dev.ymr.smartrc`。
- `protocol/` 下的常量与位打包必须与车辆固件协议逐位一致，不得"简化"或"优化"。
- **不实现依赖车辆回传的功能**（碰撞检测、圈速、位置轨迹）：该协议只写不回传，
  做不到就是做不到，要向用户说明而不是假装实现。

## 协议事实

- 驾驶帧 3 字节，20 ms 一拍。转向与油门各 0..2000，中位 1000。
  中位帧 = `3E 83 E8`。
  ```
  b0 = (steer >> 4) & 0xFF
  b1 = ((steer << 4) & 0xF0) | ((thr >> 8) & 0x0F)
  b2 = thr & 0xFF
  ```
- 命令帧：`20 01` 握手、`10 04` 读固件、`10 05` 读序列号、`21 01 xx` 辅助刹车。
- 状态帧：`20 …` 握手应答、`A0 …` 指令接受、`A1 01 xx` 刹车状态、
  `90 05 <ASCII>` 序列号、`90 04 …` 固件版本、`FF …` 丢弃。
- 扫描只接受名字非空且以 `AJ` / `AR` / `Dfu` 开头的设备。
- 型号命名按第一个 `-` 切分：`AJ1-` → Jimny 绿色、`AJ2-` → Jimny 黑色、
  `AR1-` → Rubicon 黑色。
- 出厂默认值有坑（`turn_dr=0`、`accelerator_dr=0`、`turn_middle=0` 即偏移 −450）。
  本应用用 50 / 50 / 45，改动前先想清楚手感后果。

## 音频与振动

- 引擎声是程序合成（`EngineSynth`），零素材零体积。改动后必须渲染 WAV 试听：
  ```bash
  ./gradlew :app:testDebugUnitTest --tests '*EngineRenderPreview*'
  # 输出到 app/build/audio-preview/
  ```
  不接受"看参数觉得对"。当前参数：怠速 19 Hz 点火频率、全油门 87 Hz、
  共振 52 Hz、次倍频 19 Hz、主音量 0.78。
- 打火序列 `EngineStart`：总时长 1050 ms，起动机 600 ms，132 Hz。
- 振动是连续 rumble，强度由油门幅值决定（`HapticCurve`，sqrt 曲线 + 0.06 死区，
  最大振幅 180，脉冲周期 55 ms）。不要改回变化率触发——渐进推杆永远达不到阈值。
- 断开连接必须立刻停止音频与振动；`idleThenStop()` 是幂等的，且不得再抬高增益
  （早期 bug：它开头 `setGain(1f)` 把静音重新拉满，导致断开后仍有声音）。

## 踩过的坑

- `pointerInput(Unit)` 的协程只创建一次，读外部值必须用 `rememberUpdatedState`，
  否则闭包永久捕获旧 lambda（曾导致连接后摇杆不可用）。
- AGP 9 内置 Kotlin 支持，**不能**再 apply `org.jetbrains.kotlin.android`。
- 50 Hz 帧计数不要写进 `RcUiState`，否则 Compose 永不 idle，仪器化测试报
  `ComposeNotIdleException`。低频遥测单独走限流的 `StateFlow`。
- Android 13+ 禁止静默开启蓝牙。流程是：先试 `enable()` → 失败弹一次
  `ACTION_REQUEST_ENABLE` → **绝不自动跳系统设置页**（用户明确反对跳页面）。
- 模拟器没有可用的 vibrator 服务，**振动强度无法在模拟器验证**，只能验逻辑。

## 构建

```bash
./gradlew :app:testDebugUnitTest                                       # 期望 59 通过
ANDROID_SERIAL=emulator-5556 ./gradlew :app:connectedDebugAndroidTest  # 期望 9 通过
./gradlew :app:assembleRelease --console=plain --no-configuration-cache --rerun-tasks
```

- AGP 9.5.3 / Gradle 9.9.3 / Kotlin 2.2.20 / compileSdk 37 / minSdk 26 / JDK 21。
- release 用本地 debug keystore 签名以便侧载，不要为此改成需要密码的正式 key。
- `local.properties` 需要 `sdk.dir=/Users/ymr/Library/Android/sdk`。
