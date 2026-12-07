# CamHeic — vivo 相机照片自动转存 HEIC

> LSPosed 模块：相机**新拍摄**的照片自动转换为 HEIC（HEVC 编码），并保留完整 EXIF 元数据；
> 原始 JPEG 在转换成功后删除。已有照片不受影响。

## 功能

- 只处理模块启用之后新拍的照片（通过 MediaStore `DATE_ADDED` 标记判断），历史照片零改动
- 自动等待文件写入完成（`IS_PENDING` + 文件大小稳定性检查），避免读到半截 JPEG
- 转换前验证 HEIC 可正常解码，失败则保留原始照片，不会丢图
- **EXIF 完整保留**：厂商、机型、拍摄时间、ISO、光圈、曝光时间、焦距、闪光灯、白平衡、GPS、厂商 UserComment 等
- 相册中的拍摄时间、GPS、方向等 MediaStore 字段一并迁移
- 动态照片（JPG + MP4 配对）自动跳过，保护动图
- 后台单线程转换，硬件 HEVC 编码，单张约 1–2 秒

## 原理

对相机与媒体框架的代码结构进行分析后，模块采用如下链路：

1. 在相机进程中常驻一个工作线程，轮询 MediaStore 中新出现的相机 JPEG
2. 读取 JPEG → `BitmapFactory` 解码 → `MediaCodec`（`video/hevc`，硬件编码器）编码
3. 模块内实现 HEIF 封装器，写入标准 HEIC 容器：
   - `ftyp`（heic / mif1）
   - `meta`：`hdlr`、`pitm`、`iinf`、`iloc`、`iprp`（`hvcC`、`ispe`、`colr`）、`iref/cdsc`
   - `mdat`：主图 HEVC 数据 + `Exif` item
4. 从原 JPEG 的 APP1 段提取 EXIF（TIFF 结构），作为 HEIF 的 `Exif` item 写入
5. 通过 MediaStore 插入 HEIC 记录，写入数据后删除原 JPEG 记录与文件

## 适用条件

- 目标应用：vivo 相机（`com.android.camera`）
- 系统：Android 10+（`minSdkVersion 29`），需要 LSPosed
- 模块包名：`com.dsh.camheic`，Legacy Xposed API

## 构建

依赖：

- JDK 8+（`javac`、`keytool`）
- Android SDK build-tools（含 `lib/d8.jar` 与 `apksigner`）
- `aapt`
- `android.jar`（平台 API 29+）

```bash
ANDROID_JAR=/path/to/android.jar \
BUILD_TOOLS=/path/to/build-tools \
./build.sh
# 产物：build/camheic.apk
```

## 安装

1. 安装 `camheic.apk`
2. LSPosed 管理器中启用「CamHeic」，作用域勾选 **相机**（`com.android.camera`）
3. 强制停止相机后重新打开（模块从相机进程启动时加载）

## 验证

```bash
adb logcat -s CamHeic
```

拍照后应出现：

```
jpeg 6199869B -> bitmap 3072x4096
exif 42444B
heif items=2 exif=42444
converted IMG_XXXXXXXX_XXXXXX.jpg -> IMG_XXXXXXXX_XXXXXX.heic (1601043B, del=1)
```

## 已知限制

- 转换依赖相机进程存活：拍完立刻退出相机时，会在下次打开相机时补转
- 动态照片暂不转换（保持 JPG+MP4 原样）
- 连拍时后台排队，每张约 1–2 秒

## 免责声明

本项目仅供个人学习与技术研究，属于实验性代码，不保证任何效果。

修改相机拍摄流程可能导致照片转换失败或元数据异常，请自行承担风险；
出现问题可通过禁用模块并重启相机恢复。本项目与 vivo 官方无关，
不包含、不分发任何厂商私有代码或资源。

## 许可

GNU General Public License v3.0（GPL-3.0），见 [LICENSE](LICENSE)。
