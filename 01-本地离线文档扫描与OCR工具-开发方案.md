# 项目 01：本地离线文档扫描与 OCR 工具（MintScan）开发方案

> **目标替代对象**：扫描全能王 (`com.intsig.camscanner`)  
> **建议包名**：`com.mint.scan`  
> **目标平台**：Xiaomi 14 · Android 16 (API 36) / HyperOS 3.0（兼容 Android 12+）  
> **预计开发周期**：MVP 1~2 天，完整版 3~4 天  
> **AI 编程学习重点**：CameraX / ML Kit 端侧视觉、本地图像滤波与 PDF 合成、零权限 SAF 文件读写、Android 离线加密存储

---

## 一、隐私红线与架构设计原则

之所以优先替换「扫描全能王」，是因为用户扫描的**身份证、护照、合同、发票、银行流水**属于最高敏个人资料。本项目设定以下不可逾越的隐私红线：

1. **彻底无网络权限（Zero-Network Architecture）**：
   - `AndroidManifest.xml` 中**禁止声明 `android.permission.INTERNET` 与 `ACCESS_NETWORK_STATE`**！
   - 从操作系统内核沙箱层面保证：任何代码或第三方依赖都**绝对无法**将你的证件和文档发往外部服务器。
2. **零全局相册/存储权限**：
   - **禁止申请** `READ_EXTERNAL_STORAGE`、`READ_MEDIA_IMAGES`、`MANAGE_EXTERNAL_STORAGE`。
   - 导入图片一律使用系统级 **Photo Picker**（`PickVisualMedia`）；导出 PDF/图片一律使用 **SAF**（`CreateDocument`）或系统 `FileProvider` 分享给 `LocalSend` / 群晖 `DS file`。
3. **唯一动态权限**：仅需 `CAMERA`（且设置为仅使用期间允许）。
4. **敏感文档一键焚毁与防截屏**：
   - 敏感文档浏览页可选开启 `WindowManager.LayoutParams.FLAG_SECURE`（禁止系统截屏与多任务后台缩略图泄露）；
   - 应用私有目录存储扫描件，退出或导出后支持一键清空临时缓存。

---

## 二、功能规划（分阶段迭代）

### Phase 1：MVP 最小可用版（第 1 天跑通）

- **文档自动扫描**：调用端侧文档扫描器实现自动寻边、透视拉直、手动微调四角、连续多页扫描。
- **图像增强滤镜**：原图 / 黑白增强（打印级高对比度）/ 灰度 / 彩色锐化（去除阴影底纹）。
- **防盗用自定义水印**：全屏斜向半透明水印（如 `仅限办理 XX 业务使用，他用无效`），支持调整字号、透明度、角度、颜色。
- **离线 PDF 合成与导出**：多页自由排序、删除，按 A4 尺寸合成为高清 PDF，通过 SAF 保存或直接分享。

### Phase 2：离线中文 OCR 与证件拼图（第 2~3 天）

- **100% 本地中文/英文 OCR**：点击任意扫描页提取文字，支持一键复制或导出 `.txt` / `.md`。
- **身份证/银行卡双面 A4 拼图模式**：引导拍摄正反面，自动按 1:1 真实物理比例排版到单张 A4 纸中，自动叠加防盗水印后导出 PDF，直接发打印机（可联动你手机上已装的 Brother 打印机 `com.brother.mfc.brprint`）。
- **本地文档库管理**：按文件夹/标签归档（证件、发票、合同），Room 本地数据库记录元数据。

### Phase 3：进阶体验（可选）

- **生物识别保险箱**：使用 `BiometricPrompt`（小米 14 指纹/人脸）解锁应用，保护敏感扫描件。
- **PDF 密码加密与压缩**：导出 PDF 时可选设置打开密码与画质压缩档位（应对政务网站限制 2MB 以内上传）。

---

## 三、推荐技术栈与项目结构

### 技术栈选型（针对无网离线方案权衡）

| 模块            | 推荐方案                                                                                                                                                                                            | 说明与无网注意点                                                                                                               |
|:------------- |:----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |:---------------------------------------------------------------------------------------------------------------------- |
| **语言 / UI**   | Kotlin 2.x + Jetpack Compose + Material 3                                                                                                                                                       | 现代安卓主流，AI 代码生成准确率最高                                                                                                    |
| **文档扫描与透视裁剪** | **方案 A（最快）**：Google ML Kit Document Scanner (`play-services-mlkit-document-scanner`)<br>**方案 B（彻底去 GMS/完全离线可控）**：`CameraX` + 轻量 OpenCV Android SDK（Canny 边缘检测 + 透视变换 `getPerspectiveTransform`） | 小米 14 上你已完整启用 Google Play 服务，**MVP 阶段建议用方案 A**（几行代码即可获得媲美商业软件的边缘检测与手指擦除）；若要追求连 GMS 都不依赖且完全移除 `INTERNET` 权限，V1.1 可切方案 B |
| **离线中英文 OCR** | **ML Kit Chinese Text Recognition (Bundled)** `com.google.mlkit:text-recognition-chinese`                                                                                                       | **务必选 Bundled（内置模型版）而非 Unbundled**！内置模型直接打进 APK，首次运行无需联网下载模型，完美配合无 `INTERNET` 权限                                       |
| **图像增强 / 水印** | Android 原生 `Canvas` + `ColorMatrix` / `Bitmap`（可选 OpenCV 自适应阈值 `adaptiveThreshold`）                                                                                                             | 自适应阈值能极好地消除纸张阴影，呈现“白底黑字”的扫描件质感                                                                                         |
| **PDF 合成**    | Android 原生 `android.graphics.pdf.PdfDocument`（如需加密用 `pdfbox-android`）                                                                                                                           | 零额外体积，原生支持 A4（595×842 pt）精准排版                                                                                          |
| **本地持久化**     | Room + DataStore Preferences                                                                                                                                                                    | 仅存文件名、页序、OCR 文本索引，图片存在 `context.filesDir/docs/`                                                                        |

### 推荐目录结构

```text
app/src/main/java/com/microzjs/purescan/
├── PureScanApp.kt
├── MainActivity.kt
├── data/
│   ├── local/
│   │   ├── ScanDatabase.kt          # Room 数据库
│   │   ├── DocumentDao.kt           # 文档与页面表 DAO
│   │   └── FileStorageManager.kt    # 私有目录图片管理与清理
│   └── repository/
│       └── DocumentRepository.kt
├── domain/
│   ├── image/
│   │   ├── ImageEnhancer.kt         # 黑白/增强/去阴影滤镜
│   │   ├── WatermarkRenderer.kt     # 全屏斜向水印绘制
│   │   └── IdCardCollageEngine.kt   # 身份证正反面 A4 1:1 拼图
│   ├── ocr/
│   │   └── OfflineOcrEngine.kt      # Bundled 中文离线 OCR 封装
│   └── pdf/
│       └── PdfExportEngine.kt       # 多页 A4 PDF 生成与压缩
└── ui/
    ├── home/                        # 文档列表 + 搜索 + 快捷入口（扫描/证件拼图）
    ├── viewer/                      # 多页预览、拖拽排序、滤镜切换、水印弹窗、OCR 结果抽屉
    ├── settings/                    # 指纹锁、默认水印模板、一键清缓存
    └── theme/
```

---

## 四、关键技术实现要点

### 1. `AndroidManifest.xml` 权限红线检查

```xml
<!-- 仅需相机权限；严禁出现 INTERNET / READ_MEDIA_IMAGES / QUERY_ALL_PACKAGES -->
<uses-permission android:name="android.permission.CAMERA" />
<uses-feature android:name="android.hardware.camera" android:required="false" />

<!-- 防止第三方库通过 Manifest Merger 悄悄混入网络权限 -->
<uses-permission android:name="android.permission.INTERNET" tools:node="remove" />
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" tools:node="remove" />
```

> [!TIP]
> 使用 `tools:node="remove"` 是安卓隐私开发神器——即使某个第三方库在它自己的 Manifest 里声明了 `INTERNET`，Gradle 打包合并时也会强制剔除！打包后可用 `aapt dump permissions app-release.apk` 验证权限表是否干净。

### 2. 水印核心算法要点（`WatermarkRenderer`）

- 以目标 `Bitmap` 的宽 `W`、高 `H` 创建新画布，旋转 `-30°`；
- 按平铺步长（横向 `textWidth + 120px`，纵向 `220px`）绘制 `Paint`（`alpha` 约 40~70，带轻微描边或深灰色，防止在纯白/纯黑区域失效）；
- 常见高频水印预设：`仅限银行开户使用`、`仅限实名认证使用`、`复印无效 · 日期自动填充`。

### 3. 身份证 A4 真实比例排版

- A4 在 300 DPI 下分辨率为 `2480 × 3508 px`（物理尺寸 `210mm × 297mm`）；
- 二代身份证物理尺寸为 `85.6mm × 54.0mm`，在 300 DPI 下对应 **`1011 × 638 px`**；
- 将裁剪拉直后的正面与反面分别等比缩放到 `1011 × 638 px`，水平居中，纵向留白均匀排布在 A4 画布上，再叠防水印输出 PDF，打印出来即严格 1:1 大小！

---

## 五、HyperOS 3.0 / Android 16 适配与踩坑清单

1. **Android 15/16 Edge-to-Edge 强制全面屏**：`MainActivity` 需调用 `enableEdgeToEdge()`，Compose 顶栏与底栏正确处理 `WindowInsets.statusBars` / `navigationBars`，避免按钮被小米手势条遮挡。
2. **大尺寸 Bitmap OOM 防护**：小米 14 主摄拍出的原图像素极高，处理前使用 `BitmapFactory.Options.inSampleSize` 控制单页长边在 `2480px`（约 300 DPI A4）以内，既保证打印清晰度又防止内存溢出。
3. **FileProvider 分享兼容**：导出后调起系统分享（发给 `LocalSend` / 微信 / 打印机）时，必须在 `Intent` 中加上 `FLAG_GRANT_READ_URI_PERMISSION`。

---

## 六、分步 AI 编程 Prompt 指南（直接复制开工）

### Step 1：搭建工程骨架与零网络红线

> **Prompt**：  
> 请帮我创建一个基于 Kotlin + Jetpack Compose + Material 3 的 Android 项目 `PureScan`，包名 `com.mint.scan`，`minSdk=31`、`targetSdk=36`。  
> 核心要求：  
>
> 1. 在 `AndroidManifest.xml` 中使用 `tools:node="remove"` 强制移除 `INTERNET` 和 `ACCESS_NETWORK_STATE`，确保应用绝对离线。  
> 2. 集成 `play-services-mlkit-document-scanner`（支持多页扫描）与 `com.google.mlkit:text-recognition-chinese`（内置离线模型版）。  
> 3. 先搭建主页框架（底部悬浮“扫描文档”和“证件拼图”按钮）与 Room 数据库实体（DocumentEntity、PageEntity）。

### Step 2：实现扫描流 + 滤镜 + 自定义防盗水印

> **Prompt**：  
> 请在 `PureScan` 中实现扫描结果接收与编辑页面 `DocumentViewerScreen`：  
>
> 1. 接收扫描返回的多张图片，保存到应用私有目录 `filesDir/docs/{docId}/` 并写入 Room。  
> 2. 实现 `ImageEnhancer.kt`，提供 4 种滤镜：原图、黑白扫描增强、灰度、锐化提亮，点击可实时预览。  
> 3. 实现 `WatermarkRenderer.kt`，弹窗支持自定义文字、快捷模板（自动带当天日期）、透明度与旋转角度，实时预览水印效果并应用到当前页或全部页面。

### Step 3：实现离线中文 OCR 与身份证 A4 1:1 拼图

> **Prompt**：  
> 请为 `PureScan` 增加两个核心功能模块：  
>
> 1. `OfflineOcrEngine.kt`：基于 ML Kit 内置中文模型，对当前页 Bitmap 执行完全离线的文字识别，在底部弹窗中展示可选中文本，支持“一键复制”和“导出 Markdown”。  
> 2. `IdCardCollageEngine.kt`：引导用户依次扫描身份证正面与反面，按 300 DPI A4 纸尺寸（2480×3508）和二代身份证 1:1 真实尺寸（1011×638）自动排版合成单页图片，并支持叠加防盗水印。

### Step 4：多页 A4 PDF 导出、画质压缩与安全锁

> **Prompt**：  
> 请完善 `PdfExportEngine.kt` 和隐私设置页：  
>
> 1. 支持将文档内多页图片按顺序生成标准 A4 PDF，提供“高清/均衡/小于 2MB 压缩”三档选项。  
> 2. 通过 Android SAF (`ActivityResultContracts.CreateDocument`) 导出 PDF，同时提供通过 `FileProvider` 调用系统分享的按钮。  
> 3. 增加设置项：开启 `FLAG_SECURE` 防截屏、接入 `BiometricPrompt` 指纹锁、提供“一键清空全部临时缓存”功能。

### 验收标准（ADB 真机测试）

- 执行 `adb shell dumpsys package com.mint.scan | Select-String "permission"`：确认 **不含 `INTERNET`、`READ_MEDIA_IMAGES`、`QUERY_ALL_PACKAGES`**。
- 打开手机飞行模式（彻底断网）：完成 **拍照扫描 → 黑白去阴影 → 加防盗水印 → 中文 OCR 识别 → 导出 PDF** 全流程 100% 正常。
- 验收通过后，即可直接卸载手机上的 `com.intsig.camscanner`（扫描全能王）！
