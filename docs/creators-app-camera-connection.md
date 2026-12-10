# Sony Creators’ App 连接协议调研

本文记录 Sony Creators’ App 如何发现相机、建立 Wi-Fi 连接并打开相机会话，以及这些发现对 A7C II Looks 的连接路线有什么帮助。

## 样本与验证范围

| 项目 | 值 |
| --- | --- |
| Android 应用版本 | Creators’ App 3.6.2（362611200） |
| 包名 | `jp.co.sony.ips.portalapp` |
| 基础 APK SHA-256 | `0fdb4ba20d98d180f65968570de669ed051684d68068af83c9283b9f907f51fe` |
| 签名证书 SHA-256 | `18432c0905fbcb556dfb3e3760ff45ccc7649495047a5f8cc9f08bcad7945121` |

样本来自 APKPure，基础包和 ARM64 拆分包均通过 APK 签名校验，证书指纹一致。下文依据 `classes3.dex` 的静态分析和索尼官方文档。代码出现的分支是否适用于特定机型、固件版本和操作场景，仍需实机验证。[安装包版本](https://apkpure.net/creators-app/jp.co.sony.ips.portalapp/download)

## 已确认的连接链路

| 阶段 | 实现 | APK 证据 |
| --- | --- | --- |
| BLE 发现 | 按 Sony 厂商 ID `0x012D` 过滤广播，再检查相机标志和机型码。广播包含开机状态、可配对状态和 Wi-Fi 切换能力。 | `btconnection.BluetoothLeUtil`、`btconnection.ManufacturerData` |
| 蓝牙配对 | 使用 Android `createBond()`，监听系统配对状态。配对和机身控制使用各自的 GATT 服务。 | `btconnection.internal.state.PairingState`、`BluetoothGattUtil` |
| Wi-Fi 直连 | 在已配对的连接上请求机身启动 Wi-Fi。机身报告已启动后，App 读取 SSID、密码以及可选的 BSSID，再通过 `WifiNetworkSpecifier` 和 `ConnectivityManager.requestNetwork()` 请求 Android 加入热点。手机已在目标 SSID 时，直接进入相机发现。 | `TurningWifiOnState`、`GettingWifiInfoAfterWifiOnState`、`camera.CameraConnector`、`wificonnection.connection.WifiConnection` |
| Wi-Fi 设备发现 | 在选定网络接口上发出 SSDP `M-SEARCH`，获取设备描述，并识别 Sony `urn:schemas-sony-com:service:DigitalImaging:1`。 | `camera.SingleCameraManager`、`common.device.SsdpUtil`、`common.device.DeviceDescription` |
| 相机会话 | PTP/IP 默认使用 TCP `15740`，分别初始化命令与事件通道。代码还包含按能力选择的 SSH 转发分支，以及独立的 USB PTP 分支。 | `camera.PtpIpCamera`、`ptpip.base.command.CommandInitializer`、`ptpip.base.event.EventInitializer`、`camera.SshSupportCamera`、`CameraConnector.connectPtpUsb()` |

索尼文档说明，完成首次蓝牙配对后，导入照片或遥控拍摄时，App 会通过蓝牙协调 Wi-Fi 连接。设备配置过共同接入点后，App 优先使用该接入点，无法使用时回退到相机直连。A7C II 也支持手动加入机身热点后，在 Creators’ App 里选择仅通过 Wi-Fi 连接。[首次连接](https://helpguide.sony.net/di-app/ca/v1/en/contents/CA_connect_camera.html) · [接入点连接](https://helpguide.sony.net/di-app/ca/v1/en/contents/CA_ap_connect.html) · [A7C II 智能手机连接](https://helpguide.sony.net/ilc/2360/v1/en/contents/202h_register_smartphone.html)

## 对 A7C II Looks 的实施顺序

1. **先验证 SSDP 搜索。** 分别在相机与手机接入同一局域网、手机直连机身热点时，确认 A7C II 是否响应 SSDP。记录对应的相机菜单和 Wi-Fi 状态。发现设备后，使用现有 SSH 主机密钥和机内接口检查该机身是否可写入滤镜。保留手动 IPv4 入口，覆盖相机未响应发现的情况。
2. **再验证蓝牙快捷连接。** 通过正常的用户配对流程，确认机身 Wi-Fi 能否由蓝牙启动、Android 是否能加入，以及切换完成后 A7C II Tools 的 TCP `2222` 是否可用。验收目标是相机已配对时，用户可以在 App 里选择相机并连上写入接口。
3. **USB 单独验证。** 先确认 Android 能识别机身、请求 USB 权限并建立 PTP 会话，再验证上游是否提供可用于滤镜读写的有线接口。USB 识别和 PTP 会话成功只证明传输链路可用。

Creators’ App 的相机业务会话与 A7C II Looks 的滤镜接口是两条接口路径。A7C II Looks 当前通过 A7C II Tools 的 TCP `2222` 调用机内接口。调研阶段优先验证能否复用发现和连接过程，滤镜写入继续走现有接口。

## SSDP 实验分支

在安卓 App 的「设置 → 搜索相机」发起定向 Sony DigitalImaging SSDP 查询。手机先连上相机热点或与相机接入同一 Wi-Fi。结果只列出响应来源的 IPv4 地址，点击地址后沿用现有的 SSH 主机密钥核对和机内接口测试。没有响应时可手动填写 IPv4。

这一版观察机身是否响应定向查询，首次实机测试分别记录路由器 Wi-Fi 和机身热点的结果。若某个模式只对通用查询回应，再针对该模式扩展发现。连接测试本身不写滤镜。
