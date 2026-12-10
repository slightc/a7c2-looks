# AGENTS.md

## 项目范围

Sony A7C II（ILCE-7CM2）安卓滤镜客户端。目标机身为固件 2.01，并已安装 A7C II Tools v3.11 的兼容接口。客户端通过 SSH 管理自订槽位，通过公开云端接口导入 A7Look，在手机上维护滤镜和预览。

## 代码入口

- `MainActivity.java` 管理滤镜库、云创、相机和设置界面。
- `LiveLookActivity.java` 管理手机 Camera2 生命周期，`CameraFrame.java` 读取带步长的 YUV，`LookLut.java` 从静态色彩模型烘焙实时预览 LUT。
- `CameraClient.java` 处理 SSH 主机密钥、网络选择、机身能力检查和命令。
- `LookCodec.java` 编解码滤镜和图标，`LookLibrary.java` 按色彩载荷去重并持久化显示配置。
- `PreviewCache.java` 管理参考图和缓存。`PreviewColor.java`、`LatentGrid.java` 负责预览，`CubeConverter.java` 负责离线拟合。
- `ReferenceImages.java` 和 `app/src/main/cpp/raw_reference.cpp` 负责图片与 RAW 解码。`tools/build-raw.sh` 构建 LibRaw 模块。
- `CloudLooks.java` 使用索尼云创的公开列表、详情、下载和样张接口。

Java 源文件位于 `app/src/main/java/app/a7c2/looks/`。

## 修改与验证

- 保留 A7Look /1、/2 的机身、固件和载荷校验。显示名称、图标和色彩配方可以独立修改，去重仅看色彩载荷。
- 仅写用户选中的槽位。写入结果未知时应查询相机任务状态，避免自动重发。测试机内写入时先用模拟 SSH 核对槽位和载荷，实机结果另行记录。
- 首次 SSH 连接保存主机密钥，随后核对。日志避免暴露认证信息。云端下载维持 HTTPS 和 SHA-256 核对。
- 参考图本地解码。换图后清除旧缓存，按滤镜库顺序预生成最多 50 张。修改预览需验证缓存、原图对比和数学模型。手机模拟、上游历史 JPEG 和实机效果分别记录。
- 维护第三方署名与许可。签名密钥、编译产物和本机配置保留在 Git 之外。
- 构建见 [README](README.md)。涉及 RAW 时用实际 ARW 和 DNG 核对像素解码及 APK 中的 ABI。
- 提交消息使用英文，末尾附 `Co-authored-by: Hans <1433255094@qq.com>`。
