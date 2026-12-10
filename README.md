# A7C II 滤镜 0.6.2

适用于已安装 A7C II Tools v3.11 机内接口的 Sony ILCE-7CM2。支持 Android 8.0 及以上。

- **滤镜库**内置 3.11 的六款配方，可搜索和导入本地 `.a7look`。按机内色彩载荷去重，改名或换图标不会生成重复条目。
- **转换 CUBE**在手机上将 2–65 格的 ST / sRGB → sRGB 3D LUT 近似拟合成机身 5×9×9 网格。当前使用 BT.601 近似模型，不实现上游的机身四阶段色彩拟合。强烈或超出网格范围的调色会被压缩，不支持 Log 输入、1D / 组合 LUT 或 DCP。
- **索尼云创**通过公开列表、详情和文件接口浏览、搜索、下载 A7Look。下载时核对服务端给出的 SHA-256，已下载的文件可直接从详情跳到本地库。
- **机内显示**独立保存机内名称和图标设置。支持沿用原图标、渲染 1–4 字的自定义缩写、使用 ST 图标。显示设置在下次写入槽位时应用。
- **相机**写入指定自订槽位或恢复 ST。先在设置保存并测试相机的 Wi-Fi IPv4，支持相机热点和同一局域网。写入确认后等存取灯停闪，关闭 Wi-Fi 和相机，断开外部供电，取电池至少一分钟，再开机进入取景后重新开 Wi-Fi。

## 样张与预览

滤镜库和索尼云创采用相同的两列布局。云创卡片加载作者的封面缩略图，详情可逐张查看。未发布样张的项目会显示占位提示。

默认参考图是 Matthias Süßen 的 [布拉诺彩色房屋](https://commons.wikimedia.org/wiki/File:Colourful_houses_in_Burano(Venice)-msu-2023-0I9A6654-.jpg)，按 CC BY-SA 4.0 分发。设置可选普通图片或 RAW。RAW 通过 LibRaw 0.22.0 本地解码至 sRGB，使用相机白平衡，从 RAW 像素生成底图。已核对 Sony A7C II/A6000 ARW 和一份 DNG，其他机型和压缩类型取决于解码器支持。底图最长边 1200 px，不上传参考图。

换参考图清除旧预览，按当前滤镜库顺序重建前 50 张，其余按需生成。滤镜卡片在副标题用文字展示机内图标缩写和滤镜来源。卡片右下角的三点按钮打开操作菜单，用户添加的滤镜可以删除。点开预览图后，可以直接选用滤镜写入槽位或用手机相机预览。

本地 A7Look /2 预览用 A7C II Tools v3.11 的非线性色彩网格响应，色调仍近似，尚未重现完整矩阵、CC1 色度和机身 ISP。离线 CUBE 拟合继续使用原先的配套网格响应。Classic Chrome 的网格在 1,331 个 RGB 点与上游 Python 输出逐通道一致。另以 [上游历史直出样片](https://github.com/QAQLeonard/a7c2-tools/blob/v3.11/README.zh-CN.md#滤镜效果对比) 做并排比较。历史样片采用旧版配方且曝光等参数有变化，绿植等场景仍存在明显色差。

导入 A7Look 和离线转换 CUBE 位于「设置 → 滤镜工具」。

## 手机相机实时预览
在预览页点「从相册选图」可对照片切换滤镜、调整参数或查看原图。点「返回摄像头」继续实时取景。

从本地滤镜的菜单选择「用手机相机预览」，或在「相机」页点「用手机相机实时预览」。授权后可以实时切换滤镜、原图和镜头。退出预览会关闭手机摄像头。这一流程不需要连接 A7C II，也不写入机身。

实现参考 [sony-look-lab](https://github.com/slightc/sony-look-lab) 的先烘焙 33³ LUT、再逐帧查表的方式。Android 读取 Camera2 的 YUV 输出，并在后台用预先烘焙的 LUT 做三线性插值。输入是手机已处理的摄像头画面。sony-look-lab 内置的 A7M5 外观数据与本项目可导入的 A7C II A7Look 使用不同参数来源，因此实时预览的 LUT 从本项目现有的 `PreviewColor` 烘焙，两者共用同一颜色模型。

## 构建和资源

用 Android Studio 打开仓库根目录。命令行构建需要 JDK 17、Gradle 8.9 和 Android SDK 35。在 Linux 上准备 NDK r25c 或兼容版本，然后执行：

```sh
ANDROID_NDK_HOME=/path/to/android-ndk-r25c tools/build-raw.sh
gradle :app:assembleDebug
```

构建脚本下载并校验 LibRaw 0.22.0，默认生成 arm64-v8a、armeabi-v7a、x86_64 和 x86 的模块。可以传入指定 ABI，例如 `tools/build-raw.sh arm64-v8a`。生成的模块不进版本控制。APK 输出在 `app/build/outputs/apk/debug/`，覆盖已有安装需要相同签名证书。

六款外观取自 [A7C II Tools v3.11](https://github.com/QAQLeonard/a7c2-tools/releases/tag/v3.11) Windows 发布包的 `Profiles/slot1.a7look` 至 `slot6.a7look`。载荷由同标签的 `cameraoperations.look_rows` 转成机内格式，ST 使用 `direct_slot_default`。SHA-256 见 `app/src/main/assets/looks.json`，许可与署名见 `app/src/main/assets/notices/`。

## 使用

1. 手机连接相机热点，或与相机接入同一 Wi-Fi。在「设置」输入相机 IPv4 并测试连接。
2. 选择滤镜，在「相机」页指定槽位并写入，或恢复 ST。
3. 按应用提示冷重启相机，进入取景后打开 Wi-Fi，核对滤镜显示和图标。

已在桌面校验 ARW/DNG 解码、预览缓存失效和 50 张上限。Android 真机界面和实体相机写入仍待验收。维护说明见 [AGENTS.md](AGENTS.md)。

## 手机相机预览与拍照

在滤镜卡片菜单中选择「用手机相机预览」。可调整对比度、高光、阴影、褪色、饱和度、锐度、锐度范围、清晰度、曝光补偿和白平衡。曝光及白平衡用于软件渲染，手机会继续控制传感器曝光。渲染参考 Sony Look Lab 的参数范围和系数。手机画面使用自己的色彩处理模型与相机输出，DRO 仍仅适用于 Sony Look Lab 的 RAW 流程。

取景使用 Camera2 支持的较小 YUV 流，目标上限为照片宽高各一半，并限制在 1920 × 1080 以内。拍照使用当前镜头普通 Camera2 JPEG 流中最大尺寸。照片应用快门按下时的滤镜参数并保存到系统相册。原图模式保存相机输出的 JPEG。
