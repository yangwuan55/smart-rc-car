# 真车连接后自动断开 · 排查记录

> 现象：真车连接成功后数秒到数十秒自动断开，车随之关闭。
> 复现环境：手机 PKR110（OnePlus/OPPO，Android 17），无线 adb；车 `AJ1-SN44388`（EC:C7:56:BA:91:61）。

## 1. 手机端日志的断连现场

```
I/bt_shim_hci:     ISO disconnection from GD, handle: 0x08, reason: CONNECTION_TIMEOUT(0x08)
W/bt_btm_sec:      btm_sec_disconnected: device:...91:61 name:AJ1-SN44388 ... reason:HCI_ERR_CONNECTION_TOUT
D/bt_bta_gattc:    bta_gattc_close: Peer close disconnect event ... reason:GATT_CONN_TIMEOUT
D/BluetoothGatt:   onClientConnectionState() status=8 connected=false
```

不是手机主动断开，也不是 App 调用了 `disconnect()`：是链路监督超时（连接参数
interval=7.5 ms / supervision timeout=4 s），即**车端射频停止发送任何数据**。

## 2. 实验矩阵（同一手机、同一辆车、同一 App 构建）

| 实验 | 发送内容 | 结果 |
| --- | --- | --- |
| A | 连接后**不发**驱动帧（仅握手/参数/电量） | 存活 2 分半以上 |
| B | 恒定中位驱动帧，带响应写 | 10~97 s 内断开 |
| C | 恒定中位驱动帧，无响应写 | 存活 2 分钟以上 |
| D | 快速大幅摆动（极值间 60 ms 切换） | **8 s** 断开 |
| E | 恒定极值（转向 1696 / 油门 1900），60 s、2842 帧 | 存活 |
| F | 快速小幅摆动（±50），75 s | 存活 |
| G | 快速大幅摆动 + 斜率限制，同一连接 | 90 s+ 存活；**关掉斜率限制后 19 s 断开** |

D 的现场：手机端出现 `BTA_GATTC_CONGEST_EVT`（发送缓冲被填满，车不再收包），
车端 5 s 一次的 `0x20` 保活帧也同时停止 → 4 s 后监督超时。
断开后车自动关机（用户观察），车端没有收到任何关机命令（协议里也没有）。

G 断连前最后 50 帧：`12c064 12c064 12c064 12c76c ... 6a476c`（极值来回跳变）。

**结论：车端无法承受瞬时的大幅反向指令。** 极值本身、数据量、小幅变化都没问题；
只有「大幅度 + 快速变化」会在数秒内让车停止应答。斜率限制消除了该触发条件。

## 3. 与原版 APK 的协议差异（已修正的部分）

| 项 | 原版 `com.rcfans` | 重写版（修复前） | 状态 |
| --- | --- | --- | --- |
| 握手时机 | 连接后 1 s | 与 50 Hz 驱动帧抢写锁，实测晚 9 s | 已修：首帧驱动前必须握手 |
| 参数读取 | 收到 `A0` 后 200 ms 间隔发 `10 04`/`10 05` | 被驱动帧饿死，从未发出 | 已修 |
| CCCD 订阅 | 先 char2，在其回调里再订 char5 | 连续两次写，第二个被栈丢弃 | 已修 |
| 假握手状态 | 无 | `onServicesDiscovered` 里伪造 `HandshakeAccepted` | 已删 |
| MTU | 不请求 | `requestMtu(247)`（实测协商失败） | 已删 |
| char3 写类型 | `WRITE_TYPE_NO_RESPONSE`（`setWriteType(1)`） | 带响应写 | 已改为无响应 |
| 出厂 DR | 转向 20 %、油门 40 %（`turn_dr=0`/`accelerator_dr=0`） | 默认 70 % / 90 % | **保留更大的行程**（手感），用斜率限制补偿 |

原版出厂的低行程是它「不容易触发」的原因之一：一次满杆只变化 ±200/±400，
而重写版默认一次满杆变化 ±700/±900。

## 4. 已实施的缓解

`AxisSlewLimiter`（`protocol/AxisSlewLimiter.kt`）：每 20 ms 帧最多变化 120 个逻辑单位
（全行程 0→2000 约 340 ms，-700→+700 反向约 240 ms），电机永远看不到瞬时方向翻转。
默认参数与端点不变，仅限制变化速率。单元测试见 `AxisSlewLimiterTest`。

## 5. 实验工具（保留用于回归）

`tools/car_experiment.sh` 通过 `files/stress.txt` 在运行时切换压力模式（无需重装）：

```
mode=off        正常驾驶（斜率限制生效）
mode=alternate  脚本化快速摆动，hold 为每极值的帧数，samp/tamp 为幅度，slew=1 经过斜率限制
mode=const      恒定极值
```

判别表：

| 结果 | 结论 |
| --- | --- |
| const 长期存活，alternate 快速断开 | 「变化速率」是致命因素 |
| alternate 小幅度（samp=50）也快速断开 | 固件对变化模式敏感，与电机电流无关 |
| alternate 小幅度存活、大幅度断开 | 电机电流/供电跌落驱动 |
