# AGENTS.md

## 项目范围

Sony A7C II（ILCE-7CM2）安卓滤镜客户端。目标机身为固件 2.01，并已安装 A7C II Tools v3.11 的兼容接口。客户端通过 SSH 管理自订槽位，通过公开云端接口导入 A7Look，在手机上维护滤镜和预览。

## 代码入口

- `MainActivity.java` 管理滤镜库、云创、相机和设置界面。
- `LiveLookActivity.java` 管理手机 Camera2 生命周期，`CameraFrame.java` 读取带步长的 YUV，`LookLut.java` 从静态色彩模型烘焙实时预览 LUT。
- `CameraClient.java` 处理 SSH 主机密钥、网络选择、机身能力检查和命令。
- `LookCodec.java` 编解码滤镜和图标，`LookLibrary.java` 按色彩载荷去重并持久化显示配置。
- `PreviewCache.java` 管理参考图和缓存。`PreviewColor.java`、`NativeLook.java`、`LatentGrid.java` 负责预览，`CubeConverter.java` 负责离线拟合。
- `ReferenceImages.java` 和 `app/src/main/cpp/raw_reference.cpp` 负责图片与 RAW 解码。`tools/build-raw.sh` 构建 LibRaw 模块。
- `CloudLooks.java` 使用索尼云创的公开列表、详情、下载和样张接口。

Java 源文件位于 `app/src/main/java/app/a7c2/looks/`。

## 修改与验证

- 保留 A7Look /1、/2 的机身、固件和载荷校验。显示名称、图标和色彩配方可以独立修改，去重仅看色彩载荷。
- 仅写用户选中的槽位。写入结果未知时应查询相机任务状态，避免自动重发。测试机内写入时先用模拟 SSH 核对槽位和载荷，实机结果另行记录。
- 首次 SSH 连接保存主机密钥，随后核对。日志避免暴露认证信息。云端下载维持 HTTPS 和 SHA-256 核对。
- 参考图本地解码。换图后清除旧缓存，按滤镜库顺序预生成最多 50 张。修改预览需验证缓存、原图对比和数学模型。中性色彩回归：`tools/preview-test/run.sh ../sony-look-lab`，基准及限制见 `docs/a7look-preview.md`。手机模拟、上游历史 JPEG 和实机效果分别记录。
- 维护第三方署名与许可。签名密钥、编译产物和本机配置保留在 Git 之外。
- 构建见 [README](README.md)。涉及 RAW 时用实际 ARW 和 DNG 核对像素解码及 APK 中的 ABI。
- 提交消息使用英文，末尾附 `Co-authored-by: Hans <1433255094@qq.com>`。

## Android 发布签名

发布版沿用 v0.6.6 和 v0.6.7 的 APK 签名证书。密钥库格式为 PKCS#12（`.p12`），证书主题为 `CN=A7C2 Looks Debug`，证书 SHA-256 为：

```text
eca62c54d7169134f11dfd9e0e4b755dff09e1077785c326d3118e7e229ba4f7
```

有权限的维护者可从 [Google Drive 签名备份](https://drive.google.com/drive/folders/1d-RWAI5L9mOOhjiCdieJriwOaNfkhmzT) 或签名环境取用原有密钥库。设置以下环境变量，密钥库和口令保留在 Git 之外，口令通过签名环境注入。

| 变量 | 用途 |
| --- | --- |
| `A7C2_SIGNING_KEYSTORE` | 原始 `.p12` 密钥库的本地路径 |
| `A7C2_SIGNING_KEY_ALIAS` | 密钥库中的签名条目别名 |
| `A7C2_SIGNING_STORE_PASSWORD` | 密钥库口令 |
| `A7C2_SIGNING_KEY_PASSWORD` | 私钥条目口令 |

按 README 准备 Android 构建工具和 RAW 模块。在仓库根目录执行以下命令，确保 Android SDK Build Tools 中的 `apksigner` 和 `zipalign` 可用。

```bash
set -euo pipefail

gradle :app:assembleRelease
unsigned_apk=app/build/outputs/apk/release/app-release-unsigned.apk
# 示例文件名，发布时替换为当前版本。
signed_apk=app/build/outputs/apk/release/A7C2-Looks-0.6.7.apk

zipalign -c 4 "$unsigned_apk"
apksigner sign \
  --ks "${A7C2_SIGNING_KEYSTORE:?}" \
  --ks-type PKCS12 \
  --ks-key-alias "${A7C2_SIGNING_KEY_ALIAS:?}" \
  --ks-pass env:A7C2_SIGNING_STORE_PASSWORD \
  --key-pass env:A7C2_SIGNING_KEY_PASSWORD \
  --out "$signed_apk" "$unsigned_apk"

apksigner verify --verbose --print-certs "$signed_apk"
sha256sum "$signed_apk"
```

发布前确认签名验证成功，证书 SHA-256 与上面的指纹及上一版公开 APK 一致。核对包名为 `app.a7c2.looks`，版本名与发布标签一致，`versionCode` 大于上一版。把 **APK 文件**的 SHA-256 写入发布说明。
