# ADR-0009：变更单独立建模，状态机确定性推进

## 状态
已采纳

## 背景
重启、放行端口、退款等写操作影响面大。仅有「工单审批」一层保护，无法表达影响面、回滚计划与多审批人会签；把变更元数据塞进工单会把工单模型撑爆。

## 决策
- 新增 `change_request` 与 `change_approval` 两张表；`ticket_id` 可空，支持独立计划变更。
- 生命周期固定：`DRAFT → PENDING_APPROVAL → APPROVED/REJECTED → SUCCEEDED/FAILED → ROLLED_BACK/CANCELLED`。
- 会签按不同审批人计数，(change_id, approver) 唯一；任一驳回立即 REJECTED；发起人不得自批（ADMIN 除外）。
- 只有 APPROVED 可执行，只有 SUCCEEDED 可验证，只有 SUCCEEDED/FAILED 可回滚；服务层拒绝跳步。
- 可见性复用 `AuthorizationService`：关联工单沿用工单租户/team 范围，独立变更仅运营可见。

## 后果
- 优点：变更的影响面/回滚计划/审批链/执行结果全部留痕；状态机可测试、可审计。
- 代价：执行与验证结果由调用方传入，本模块不直接操作云；真正的顺序多级审批、委托、撤回尚未实现。
- 未做：变更日历/窗口冲突检测、与 CMDB 的 CI 关联校验、自动生成回滚任务。
