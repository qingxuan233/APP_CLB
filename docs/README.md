# 文档索引（docs）

> 命名遵循 [Agent-Harness 规范](https://github.com/qingxuan233/Agent-Harness)：小写 ASCII kebab-case + 序号前缀。
> 一次性产物放 `.archify/`，不入本目录。

## 阅读顺序

1. [00-summary.md](00-summary.md) — 结论、交付物与决策点（先读）
2. [15-implementation-notes.md](15-implementation-notes.md) — 架构、HyperOS 修复、构建与验证记录
3. [10-apk-deconstruction.md](10-apk-deconstruction.md) — 原包完整静态解构与证据链
4. [14-teaching-lab.md](14-teaching-lab.md) — 教学/科研实验手册与复现命令
5. [12-refactor-roadmap.md](12-refactor-roadmap.md) — 演进路线
6. [13-rebuild-baseline.md](13-rebuild-baseline.md) — 工程模板与抽象设计
7. [11-risk-register.md](11-risk-register.md) — 风险分级（合规项仅作背景）

## 系统评审

- [16-system-review.md](16-system-review.md) — 架构 / 代码 / 交互 / UI 全局评审与后续路线（v2.17.0）
- [17-execution-plan.md](17-execution-plan.md) — P0–P2 可行性验证与执行方案
- [18-quality-audit.md](18-quality-audit.md) — 质量审计、缺陷修复与文档同步（v2.30.0）
- [19-player-refactor-plan.md](19-player-refactor-plan.md) — PlayerScreen 拆分方案（P1-1，可行性 + 分步计划）

## 决策与踩坑（稳定 ID）

| 类型 | 文件 |
|---|---|
| ADR | [adr/0001-engine-abstraction.md](adr/0001-engine-abstraction.md)、[adr/0002-storage-modes.md](adr/0002-storage-modes.md) |
| PIT | [PIT-001-magnet-and-hyperos.md](PIT-001-magnet-and-hyperos.md) |

## 架构全图

- [架构图（HTML）](../.archify/architecture-app-clb-20260718/app-clb-architecture.html) — 组件/边界/依赖关系
- [代码分析工作台（HTML）](../.archify/code-analysis-app-clb-20261201-1755/analysis/repo.analysis.html) — 耦合/复杂度/热点

## 约束

- 单文件 < 64KB；> 300 行禁止整读。
- 相对链接必须有效：`python scripts/check-docs.py`。
