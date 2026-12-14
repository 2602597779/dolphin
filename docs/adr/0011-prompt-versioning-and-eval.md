# ADR-0011：Prompt 文件版本化 + 离线评测门禁

## 状态
已采纳

## 背景
提示词直接以 `prompts/*.st` 单文件存在，修改无版本、无变更记录；分诊/回复质量只能靠人工看输出，缺少回归门禁。引入数据库 Prompt 管理/在线编辑又超出作品集范围。

## 决策
- 提示词按 `prompts/<id>/<version>.st` 存放；`prompts/manifest.yml` 记录 active 版本、owner、updated、changelog。
- `dolphin.prompts.active.<id>` 覆盖 active 版本；启动时校验文件存在，缺失快速失败，不静默回退。
- `PromptLoader` 启动打印活跃版本；`load("triage.st")` 与 `load("triage")` 等价，兼容旧调用。
- 离线评测：
  - `triage-eval.jsonl` 校验 product/type/urgency，准确率阈值 0.90；
  - `reply-eval.jsonl` 校验必须出现/禁止出现的措辞，通过率 1.0；
  - `PromptContractTest` 校验 manifest 完整性与 Prompt 关键约束。

## 后果
- 优点：改 Prompt 有版本、有变更记录、有回归门禁；配置错误启动即暴露。
- 代价：offline 评测基于脚本化桩，验证流水线与契约，不代表真实模型效果；版本切换需重启（无热更新）。
- 未做：A/B 灰度、在线编辑/审批、真实模型 live 评测、按 Prompt 版本的质量/成本对比。
