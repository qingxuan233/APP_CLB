# 磁力播（Magnet Player）交接解构与重构资料

> 本目录是 APK 逆向解构、重构实现的文档集；结论均可在 `../_analysis/` 找到原始证据，重构代码在 `../magnet-player/`。

## 阅读顺序

1. [00-执行摘要.md](00-执行摘要.md) — 结论与决策点
2. [01-APK静态解构报告.md](01-APK静态解构报告.md) — 技术与产品全貌
3. [05-教学科研改造方案.md](05-教学科研改造方案.md) — **教学/科研场景下的两条可复现基线**（原包改写 + 新工程）
4. [03-重构与优化路线图.md](03-重构与优化路线图.md) — 演进路线
5. [04-重建工程基线.md](04-重建工程基线.md) — 工程模板与抽象设计
6. [02-风险与合规清单.md](02-风险与合规清单.md) — 技术风险（合规项仅作参考，非商用可忽略）

## 两条可交付基线

| 基线 | 产物 | 用途 |
|---|---|---|
| A. 原包改写 | `../_rebuild/app_src`（完整 smali+资源工程）、`../_rebuild/dist/teaching-patched-aligned-signed.apk` | 逆向教学：混淆分析、AppKey 伪装、重建与重签名 |
| B. 现代化重构 | `../magnet-player`（Kotlin+Compose+Media3+Room） | 工程教学与后续研究：可编译、可扩展、内核可替换 |

## 证据索引（claim → evidence）

| 结论 | 证据文件 |
|---|---|
| 包结构/体积/ABI | `../_analysis/report/zip_inventory.json` |
| 权限/组件/导出状态 | `../_analysis/report/AndroidManifest.xml`、`manifest.json` |
| DEX 规模与 URL | `../_analysis/report/dex_summary.json`、`dex_strings.txt` |
| 自有类结构 | `../_analysis/report/app_tree.txt`、`app_outline.txt`、`app_classes.json` |
| SDK 调用关系 | `../_analysis/report/app_sdk_edges.txt` |
| 业务字符串/端点/Key | `../_analysis/report/app_strings_clean.txt`、`app_string_refs.json` |
| 资源字符串/本地化 | `../_analysis/report/res_strings.json` |
| 布局/配置 XML | `../_analysis/report/res_xml/` |
| 原生库能力面 | `../_analysis/report/native_strings.txt` |
| 签名/完整性 | `../_analysis/scripts/probe_signature.py`、`probe_dex.py` |
| 迅雷 SDK 接口面 | `../_rebuild/app_src/smali/com/xunlei/downloadlib/XLTaskHelper.smali` |

## 环境与复现

- 工具链与版本、一键命令见 [05-教学科研改造方案.md](05-教学科研改造方案.md) 第 1、5 节。
- 静态分析脚本在 `../_analysis/scripts/`（依赖 androguard）。
- jadx 1.5.7 对该混淆 DEX 反编译不收敛，故采用 DEX 指令字符串 + 调用边 + 资源 + 原生符号的证据链。
