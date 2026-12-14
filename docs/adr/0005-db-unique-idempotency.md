# ADR-0005：入口幂等交给数据库唯一约束

## 状态
已采纳

## 背景
客户重复点击、网络重试、IM/告警平台重投都会产生重复请求。应用层「先查再写」在多实例下有竞态窗口。

## 决策
- 提交幂等：`request_idempotency(scope, idem_key)` 复合主键。scope 绑定租户或内部渠道，idem_key 是客户端 `requestId`。
- 先查命中直接回放首次工单（`duplicated=true`）；未命中则创建后回写，唯一约束冲突时读回胜出者。
- 回复幂等：`ticket_message(ticket_id, client_msg_id)` 唯一约束 + 服务层判重。
- IM 回调幂等：`im_callback_record(platform, callback_id)` 复合主键，重复投递回放首次结论。

## 后果
- 优点：「只执行一次」由存储层保证，多实例安全。
- 代价：并发重复提交可能留下一条已创建但未推进的工单（极窄竞态），当前不自动清理。
- 未做：幂等记录 TTL 清理。
