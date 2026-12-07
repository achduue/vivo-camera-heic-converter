# 实现说明 / How it works

## 中文

### 1. 触发与范围
模块在相机进程（`com.android.camera`）加载后启动一个工作线程，每 1.5 秒查询一次
MediaStore 中 `DATE_ADDED` 大于上次处理标记、且 MIME 为 `image/jpeg` 的记录。
标记在模块首次运行时写入相机进程的 SharedPreferences，因此只处理启用之后的新照片。

### 2. 安全策略
- 跳过 `IS_PENDING != 0` 的记录（相机还在写文件）
- 文件修改时间小于 2 秒或两次读取大小不一致时，等待下一轮
- 转换完成后再次确认文件大小未变化，防止读到半截文件
- HEIC 先在应用缓存目录生成并解码验证，通过后才写入相册并删除原 JPEG
- 连续失败 3 次才跳过该照片，避免死循环

### 3. 编码
`BitmapFactory` 解码 JPEG → `MediaCodec` 硬件 HEVC 编码器（`video/hevc`，输入 Surface）→
收集编码器输出的 AnnexB 码流与 codec config（VPS/SPS/PPS）。

### 4. HEIF 封装
自研 HEIF 封装器写出单张图片的 HEIC：
- `ftyp`：主品牌 `heic`，兼容 `mif1`、`heic`
- `meta`：
  - `hdlr`（pict）、`pitm`（主图 item 1）
  - `iinf`：item 1 `hvc1`，item 2 `Exif`
  - `iloc`：两项的偏移与长度（4 字节偏移/长度）
  - `iprp/ipco`：`hvcC`（由 VPS/SPS/PPS 重建）、`ispe`（宽高）、`colr`（nclx，BT.709/sRGB/全范围）
  - `ipma`：主图关联 hvcC/ispe/colr；Exif 项无属性
  - `iref/cdsc`：Exif item 指向主图，表示「描述关系」
- `mdat`：主图数据为 4 字节长度前缀的 HEVC NAL；随后是 `Exif` item
  （4 字节偏移 0 + 原 JPEG APP1 中的 TIFF 数据）

### 5. 元数据
MediaStore 层面复制 `DATE_TAKEN`、`LATITUDE`、`LONGITUDE`、`ORIENTATION`；
文件内保留完整 EXIF（含 GPS 与厂商字段）。

## English

### 1. Trigger and scope
Once the module loads in the camera process (`com.android.camera`), a worker thread queries
MediaStore every 1.5 s for `image/jpeg` rows with `DATE_ADDED` greater than the last processed
mark. The mark is stored in the camera process SharedPreferences on first run, so only photos
taken after enabling the module are processed.

### 2. Safety
- Skip rows with `IS_PENDING != 0` (the camera is still writing)
- Wait if the file was modified less than 2 s ago or its size changed between polls
- Re-check the file size after conversion to avoid reading a partially written JPEG
- The HEIC is generated in the app cache directory and decoded for validation before it is
  inserted into MediaStore and the original JPEG is deleted
- Give up on a photo only after 3 consecutive failures

### 3. Encoding
`BitmapFactory` decodes the JPEG → hardware `MediaCodec` HEVC encoder (`video/hevc`, Surface
input) → collect the AnnexB bitstream and codec config (VPS/SPS/PPS).

### 4. HEIF muxing
The in-module HEIF muxer writes a single-image HEIC:
- `ftyp`: major brand `heic`, compatible `mif1`, `heic`
- `meta`:
  - `hdlr` (pict), `pitm` (primary item 1)
  - `iinf`: item 1 `hvc1`, item 2 `Exif`
  - `iloc`: offsets/lengths of both items (4-byte offset/length)
  - `iprp/ipco`: `hvcC` (rebuilt from VPS/SPS/PPS), `ispe` (dimensions), `colr` (nclx, BT.709 /
    sRGB / full range)
  - `ipma`: the primary image associates hvcC/ispe/colr; the Exif item has no properties
  - `iref/cdsc`: the Exif item references the primary image (description relationship)
- `mdat`: the primary image data is length-prefixed HEVC NAL units, followed by the `Exif` item
  (4-byte offset 0 + TIFF data from the original JPEG APP1 segment)

### 5. Metadata
At the MediaStore level, `DATE_TAKEN`, `LATITUDE`, `LONGITUDE` and `ORIENTATION` are copied; the
file itself keeps the full EXIF payload (including GPS and vendor fields).
