# Architecture

应用分三层：界面只读状态、只发意图；ViewModel 负责控制循环与状态机；传输层只管收发字节。
每层只做一件事。

```
┌──────────────────────────────────────────────────────────┐
│  Compose UI                                              │
│  DriveScreen / SettingsScreen / ConnectSheet             │
│  只读 RcUiState，只发 intent（lambda）                    │
└───────────────────────┬──────────────────────────────────┘
                        │  setSteering(0..2000) / toggleLight() / connect(addr)
┌───────────────────────▼──────────────────────────────────┐
│  RcViewModel                                             │
│  · 20 ms 控制循环（协程，不是 Thread）                     │
│  · 连接状态机 + 事件归并                                  │
│  · 把 AxisShaper 的结果交给 transport                    │
└───────────────────────┬──────────────────────────────────┘
                        │  sendDrive(ByteArray) / sendLight(Boolean)
┌───────────────────────▼──────────────────────────────────┐
│  RcBleTransport        （或 VirtualRcCar）                │
│  · 扫描 / 连接 / 服务发现 / CCCD 订阅                      │
│  · Mutex 串行化写入，18 ms 间隔                           │
│  · 把 GATT 回调翻译成 RcEvent                             │
└───────────────────────���──────────────────────────────────┘
                        │  BluetoothGatt
                    RC 车固件
```

## 数据流

**下行（控制）**

```
摇杆拖动 → 归一化 -1..1 → 0..2000（逻辑量纲，1000 为中位）
        → AxisShaper（DR、中位、限速）
        → RcFrameEncoder.driveFrame(steer, throttle)   // 3 字节
        → RcBleTransport.sendDrive()                   // Char3, WRITE_TYPE_DEFAULT
```

每 20 ms 一次，即 50 Hz。

**上行（遥测）**

```
Char2 notify → RcFrameDecoder.decode()
             → RcEvent.Status(FirmwareVersion / SerialNumber / DragBrake / …)
Char5 notify → RcEvent.Battery(percent)
             → RcViewModel.handleEvent() → RcUiState
```

## 两个关键设计决定

### 1. 控制循环与重组解耦

50 Hz 写特征很容易顺带把 UI 状态也 50 Hz 改一遍，结果整块 Compose 每帧失效。
这里帧计数走独立 `StateFlow` 并限流到 4 Hz，`RcUiState` 只在真正变化时更新
（连接、电量、固件、开关）。这不是微优化：它直接决定了仪器化测试能否拿到 idle。

### 2. 写入串行化 + 背压

`BluetoothGatt.writeCharacteristic` 是**一次一个**的异步 API，并发调用会返回 `false`
并静默丢帧。这里用 `Mutex` 保证互斥，并在临界区内只等待 18 ms；慢外设不会堆积旧输入
（下一帧覆盖上一帧，摇杆数据本就只有最新值有意义）。

## 为什么保留「演示模式」

模拟器没有 BLE 外设，真车也不可能一直开着。`VirtualRcCar` 接收的是**已经编码好的真实 3 字节帧**，
再按协议的 12 位转向 + 12 位油门位布局解回来，驱动一个含阻力、转向速率与电量消耗的极简物理模型。
它既是演示，也是端到端回归测试：帧布局一错，雷达上的速度与航向立刻不对。
