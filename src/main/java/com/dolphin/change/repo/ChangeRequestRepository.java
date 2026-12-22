package com.dolphin.change.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** 变更单仓库(表 change_request) */
public interface ChangeRequestRepository extends JpaRepository<ChangeRequestEntity, Long> {

    List<ChangeRequestEntity> findTop100ByOrderByIdDesc();

    List<ChangeRequestEntity> findTop100ByStatusOrderByIdDesc(String status);

    List<ChangeRequestEntity> findByTicketIdOrderByIdDesc(String ticketId);

    /** Agent 只读工具:按 CI 回查近期变更(时间窗内,最多 20 条) */
    List<ChangeRequestEntity> findTop20ByCiRefAndCreatedAtAfterOrderByIdDesc(String ciRef,
                                                                            java.time.Instant since);

    /** 工单执行链幂等:同一工单+来源动作+目标只复用一张未终结的变更 */
    Optional<ChangeRequestEntity> findFirstByTicketIdAndSourceActionAndSourceTargetAndStatusInOrderByIdDesc(
            String ticketId, String sourceAction, String sourceTarget, Collection<String> statuses);

    /** 工单当前活跃变更(审批/执行结果回写用):按最新一张未终结变更定位 */
    Optional<ChangeRequestEntity> findFirstByTicketIdAndStatusInOrderByIdDesc(
            String ticketId, Collection<String> statuses);
}
