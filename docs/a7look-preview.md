# A7Look /2 Android 色彩预览

## 基准与范围

- Web: [sony-look-lab f9b0410](https://github.com/slightc/sony-look-lab/tree/f9b04102a8b0d9535cc7ef3c7180e31a046166de)，参考 `docs/a7look.md`、`a7look.js`、`index.html` 的 LM16 / ST 反解及 `tests/a7look.cjs`。
- Android 修改前: [a7c2-looks faba47f](https://github.com/slightc/a7c2-looks/tree/faba47ff7bde33821483306ad194961bb54204e8)。
- Android 原有 /2 数据已保存 128 点 Gamma 横轴、baseline / fitted 各 276 字节矩阵、8 项 CC1 及 128 点 Gamma 纵轴。原预览只按 RGB 逐通道叠加 Gamma 差值，再应用 `LatentGrid`，没有正确反解 ST 或应用 LM16 / CC1。

## 实现

1. 对 /2 的普通 RGB 参考图和手机画面，按 ST 输入假设反解 baseline：亮度 Gamma、局部色度与高光去色、CC1、主 Gamma 和 LM16（连续色相插值，四轮反解）。
2. 对反解得到的 LM16 RGB，使用 fitted 正向计算：离散色相的线性及二次矩阵、Windows 风格 float32 主 Gamma、有效 CC1、局部色度补偿、高光去色、亮度 Gamma / 中性褪色，再施加 5×9×9 非线性残差。残差在浮点域运行，直到 LUT 烘焙才量化。
3. 静态样张、相册及实时手机预览共用 33³ LUT。中性参数按准确网格坐标烘焙，不先量化输入节点。每次烘焙使用固定的工作数组，不在逐像素路径计算矩阵或残差。已有 LUT 的整数三线性插值不变，表大小约 140 KiB。
4. 六款内置配方的 baseline 与 Gamma 横轴完全相同。单条有界、不可变的 ST 反解网格缓存（约 842 KiB）按完整横轴和 baseline 字节匹配，不按名称、图标或引用 SHA 匹配；更换 baseline 自动失效。并发读取只会观察到完整的缓存。
5. 更新磁盘预览缓存版本，保留旧目录清理；六张内置样张用生产 Java 路径重生成，保留 1200×795 尺寸及 JPEG 压缩。原配方载荷、图标、/1 旧照片阶段与线性残差行为不变，CUBE 转换、相机协议、连接和写入逻辑不变。

## 回归验证

需要 Node 22+、Python 3（标准库）、JDK 11+ 和包含修改前提交的 Git 历史。Web 参考代码建议固定为上述提交：

```sh
tools/preview-test/run.sh ../sony-look-lab
# 可选：安装 Pillow 后重生成内置样张
tools/preview-test/run.sh ../sony-look-lab --thumbnails
```

先执行 Web 自身测试。测试从 Android 原有六个 `look*.bin` 解包对应 /2 配方，直接调用 Web 页面中的代码，不复制 Web 运算作为另一份“参考实现”。独立 JVM 编译生产 Java 色彩类；只从 LookCodec 原源码提取不依赖 Android 的包头 / 图标解包函数，不运行 Android JSON、Bitmap 或 Camera2 代码。

每款配方使用以下数据：

- 35,937 个均匀 ST RGB 节点：逐项比较 baseline 反解及 fitted 浮点正向。
- 35,937 个均匀 LM16 输入节点，范围 0–32767：直接比较两端正向算子。
- 35,937 个固定随机种子的 8-bit RGB 输入：Android 实际 33³ 整数插值与 Web 33³ **未量化**浮点节点的三线性插值比较。旧 Android 静态和实时模型也使用相同输入及参考。
- /1 的有符号残差及旧 tone 阶段随机回归、图标包裹、alpha 保留、零残差、baseline 缓存失效、中性静态/实时一致性检查。

RGB RMSE 与最大绝对误差以 0–255 通道单位计；ΔE00 使用 sRGB、D65 白点下的 CIELAB（Sharma 参考向量校验）。核心测试不含半精度 GPU 纹理舍入。测试门槛：两种直接计算的 RGB RMSE < 0.01、最大误差 < 0.2；实际 LUT RGB RMSE < 1、平均 ΔE00 < 0.5，且优于旧静态和实时路径。

## 结果

结果及运行环境见下表（2026-12-12，rockpi4b ARM64 / OpenJDK 11、Node 22）。以下指标是软件算法对照，不是相机直出的色差。

| 配方 | 旧静态 RGB RMSE | 旧实时 RGB RMSE | 新 RGB RMSE | 旧静态 ΔE00 均值 | 旧实时 ΔE00 均值 | 新 ΔE00 均值 | 新 ΔE00 P95 | 新 ΔE00 最大 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Classic Negative | 32.014 | 31.874 | 0.457 | 10.658 | 10.629 | 0.241 | 0.550 | 1.739 |
| Classic Chrome | 23.644 | 23.582 | 0.450 | 6.869 | 6.869 | 0.219 | 0.485 | 1.574 |
| Nostalgic Negative | 19.752 | 19.686 | 0.445 | 6.355 | 6.353 | 0.211 | 0.463 | 1.525 |
| Astia | 14.893 | 14.815 | 0.434 | 4.350 | 4.347 | 0.190 | 0.432 | 1.490 |
| Positive Film | 33.408 | 33.360 | 0.442 | 8.983 | 8.975 | 0.208 | 0.479 | 1.446 |
| Negative Film | 31.621 | 31.543 | 0.445 | 10.740 | 10.712 | 0.233 | 0.505 | 1.457 |

两类直接算子的最大 RGB 误差均不超过 3.4×10⁻¹³；baseline 反解最大误差约 9.1×10⁻¹³ LM16 单位。新 LUT 最大 RGB 误差为 1.809。全部回归通过（退出码 0）。

| 配方 | 首次烘焙 ms | 复用基线 ms | 随机 RGB 插值 MP/s |
|---|---:|---:|---:|
| Classic Negative | 347.33 | 86.58 | 14.69 |
| Classic Chrome | 319.23 | 141.14 | 13.02 |
| Nostalgic Negative | 331.99 | 80.28 | 12.66 |
| Astia | 361.53 | 86.41 | 3.73 |
| Positive Film | 324.61 | 86.87 | 14.66 |
| Negative Film | 317.15 | 61.94 | 13.23 |

计时为 ARM64 主机单次 JVM 微基准，会受 JIT、负载和调频影响（其中一轮插值明显偏慢）；不包含 Camera2、YUV 转换、空间处理或 UI，不能据此承诺手机实际帧率。实时逐像素插值代码未修改。

## 限制

- 此补丁验证中性参数下的统一软件颜色模型，而非真实相机 ISP。非 ST 的手机照片、不同白平衡和曝光、剪切高光及传感器响应会造成额外色差。
- Android 的 RAW 参考图现有流程先解码为 sRGB 再按 ST 处理，未移植 Web 的线性 RAW / rgb_cam 入口或 DRO；非中性滑块仍为既有安卓近似。
- 未运行 Android Gradle APK 构建（测试主机无 Android SDK/Gradle），未操作手机或 Sony 相机，未发布 Release。

## 来源与许可

保留 APK 内 [PolyForm Noncommercial 1.0.0、上游署名及 R5ColorLab MIT](../app/src/main/assets/notices/)；响应系数固定于上游 7d99d5e，未添加新的外部配方。

Required Notice: Copyright (c) 2026 QAQLeonard, for original project-authored code.

