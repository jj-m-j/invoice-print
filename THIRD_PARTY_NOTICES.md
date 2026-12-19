# Third-Party Notices / 第三方组件许可

本项目原创代码采用 **MIT** 许可证（见 `LICENSE`）。应用中使用或参考的第三方组件如下，它们各自遵循原有许可证：

| 组件 | 版权方 | 许可证 | 链接 |
| --- | --- | --- | --- |
| COUI（COUI 17 组件库，衍生自 Miuix） | suqi8, compose-coui-ui contributors, YuKongA 等 | Apache-2.0 | https://github.com/suqi8/coui |
| PdfBox-Android（Apache PDFBox / FontBox 移植） | Tom Roush, Apache Software Foundation | Apache-2.0 | https://github.com/TomRoush/PdfBox-Android |
| Compose Multiplatform / Jetpack Compose、AndroidX（Activity、Core、Lifecycle）、Kotlin、kotlinx.coroutines、kotlinx.serialization | Google / JetBrains | Apache-2.0 | https://github.com/JetBrains/compose-multiplatform |

说明：

- `app/src/main/java/com/jjm/invoiceprint/ui/CouiBlur.kt` 与 `CouiPage.kt` 改编自 COUI 的参考脚手架代码（Apache-2.0），文件头保留了原始版权与许可证声明；本次修改为包名重命名。
- Apache-2.0 许可证全文见 `licenses/Apache-2.0.txt`，应用安装包内也附带一份：`assets/licenses/APACHE-2.0.txt`。
- Apache-2.0 是宽松许可证，允许在保留版权、许可证与修改声明的前提下使用、修改和再分发，没有非商业或附加限制；本项目自身的 MIT 许可仅适用于原创代码，不改变上述第三方组件的许可证。
