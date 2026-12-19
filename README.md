# 发票打印 (Invoice Print)

基于 [COUI](https://github.com/suqi8/coui)（ColorOS 17 风格 Compose Multiplatform 组件库）的 Android 发票打印工具。

## 功能

- **从微信导入**：在微信里打开 PDF 发票 →「用其他应用打开」→ 选择「发票打印」，导入即出现在列表里；也支持分享（单个/多个 PDF）到本应用。
- **应用内导入**：右上角 `+` 或空状态按钮，从系统文件选择器一次多选 PDF 发票。
- **发票处理**：从 PDF 文本（或文件名）解析发票号码、开票日期、价税合计、购买方、销货单位、票种；按发票号码 / 文件 SHA-256 自动去重。
- **一页 A4 两票**：A4 竖版上下排列，等比缩放居中，页面边距 12 pt、两票间隔 12 pt；原始发票页以矢量 Form XObject 嵌入，文字与印章保持矢量清晰。
- **排版预览**：应用内实时预览每一页 A4 的排版效果。
- **打印**：优先调用 Android 系统打印服务（`PrintManager`，A4、零打印边距），可选实体打印机或「保存为 PDF」；无法调起时降级为「打开 PDF」。
- **导出 PDF**：通过系统文件选择器保存排好版的 A4 PDF。
- **列表管理**：勾选/取消、全选、删除单张、清空列表；导入记录持久化在应用私有目录。
- 界面与文案支持中 / 英双语、浅色 / 深色模式。

## 构建

GitHub Actions 会自动执行单元测试并构建 Debug / Release APK（`.github/workflows/build.yml`），产物：

- Artifact：`invoice-print-apks`
- 滚动预发布：`latest-build` 下的 `invoice-print-release.apk`

本地构建（需要 JDK 21 与 Android SDK Platform 37.0 / Build-Tools 37.0.0）：

```bash
./gradlew testDebugUnitTest assembleRelease
```

## 技术要点

| 模块 | 说明 |
| --- | --- |
| `ui/` | COUI 17 界面（`CouiPageScaffold` + 卡片分组 + 材质模糊弹窗） |
| `data/InvoiceRepository.kt` | 导入、去重、持久化、选择状态 |
| `pdf/InvoiceProcessor.kt` | pdfbox-android：元数据解析 + A4 两票矢量合成 |
| `pdf/PdfLayout.kt` | 排版几何参数（PDF 输出与界面预览共用） |
| `print/PdfFilePrintAdapter.kt` | 系统打印服务的 PDF `PrintDocumentAdapter` |
| `print/PrintHelper.kt` | 调起系统打印 / 打开已生成的 PDF |

依赖：COUI 2.3.0（Maven Central）、pdfbox-android 2.0.27.0、Compose Multiplatform 1.11.1、Kotlin 2.4.10、AGP 9.3.1。

## 许可证

- 本项目代码：[MIT](LICENSE)
- 第三方组件（COUI、PdfBox-Android、Compose/AndroidX 等，均为 Apache-2.0）：见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 与 `licenses/Apache-2.0.txt`
- 签名：GitHub Actions 通过仓库 Secrets（`SIGNING_KEYSTORE_BASE64`、`SIGNING_STORE_PASSWORD`、`SIGNING_KEY_ALIAS`、`SIGNING_KEY_PASSWORD`）注入同一份签名证书，Debug 与 Release 共用该签名。

## 同步到 Gitee（本地脚本）

Gitee 镜像不再由 GitHub Actions 上传（GitHub Runner 到 Gitee 上传大文件很慢），改为本地/任意机器运行脚本：

```bash
# 首次配置（一次即可）
mkdir -p ~/.config
cat > ~/.config/invoice-print-mirror.env <<'CONF'
GITEE_TOKEN=你的Gitee私人令牌
GITEE_REPO=frozen520/invoice-print
CONF
chmod 600 ~/.config/invoice-print-mirror.env

# 每次 GitHub 构建完成后执行
bash scripts/mirror-gitee.sh
```

脚本行为：

1. 从 GitHub 读取最新的签名 `update.json`（优先 GitHub API，避免 raw 缓存）和 `latest-build` 的 APK；
2. 校验 APK 的 SHA-256 与清单一致（不一致会自动等待重试，兼容 CDN 延迟）；
3. 通过 Gitee OpenAPI 上传到 `dist` 分支：先传 APK，最后传 `update.json`；内容相同会自动跳过（可重复执行）；
4. 也可用 `APK_FILE=... UPDATE_JSON_FILE=...` 指定本地文件，`--help` 查看全部环境变量。

脚本只依赖 bash / curl / base64 / coreutils（grep、sed、tr、sha256sum、sha1sum、wc、mktemp），不需要 python3。

### 在 MT 管理器里直接运行

1. MT 管理器侧边栏 → 终端模拟器，首次按提示安装「终端扩展包」（提供 bash、curl、coreutils）。
2. 把 `scripts/mirror-gitee.sh` 复制到手机（例如 `/sdcard/Download/mirror-gitee.sh`）。
3. 在脚本同目录放一个 `mirror-gitee.env`（或者放 `~/.config/invoice-print-mirror.env`）：
   ```
   GITEE_TOKEN=你的Gitee私人令牌
   GITEE_REPO=frozen520/invoice-print
   ```
4. 运行方式任选：
   - MT 终端里输入：`bash /sdcard/Download/mirror-gitee.sh`
   - 或在 MT 中长按脚本 → 属性/设置 → 执行环境选「扩展包环境」→ 执行。

> 不要把写了 Gitee token 的脚本副本提交到公开仓库；仓库里的版本不包含 token。
