package com.dolphin.identity;

import com.dolphin.identity.repo.AppUserEntity;
import com.dolphin.identity.repo.AppUserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * 运营人员种子数据:表空才灌,可重复启动幂等。
 *
 * <p>demo key 为固定明文,仅用于 offline 演示与 README 剧本;生产环境凭证
 * 应由统一身份/入驻流程发放,不经过本类。
 */
@Component
public class OperatorSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(OperatorSeeder.class);

    public static final String DEMO_KEY_ADMIN = "op-demo-admin";
    public static final String DEMO_KEY_APPROVER = "op-demo-approver";
    public static final String DEMO_KEY_AGENT = "op-demo-agent";
    public static final String DEMO_KEY_VIEWER = "op-demo-viewer";

    private final AppUserRepository repository;

    public OperatorSeeder(AppUserRepository repository) {
        this.repository = repository;
    }

    @Override
    public void run(String... args) {
        if (repository.count() > 0) {
            log.info("[identity] 运营人员表已有 {} 条数据,跳过种子灌入", repository.count());
            return;
        }
        Instant now = Instant.now();
        repository.save(new AppUserEntity("u-admin", "admin", "运营管理员",
                AppUserService.hash(DEMO_KEY_ADMIN), PasswordHasher.hash(DEMO_KEY_ADMIN),
                Role.ADMIN, "team-ops", true, now));
        repository.save(new AppUserEntity("u-approver", "approver", "审批专员",
                AppUserService.hash(DEMO_KEY_APPROVER), PasswordHasher.hash(DEMO_KEY_APPROVER),
                Role.APPROVER, "team-ops", true, now));
        repository.save(new AppUserEntity("u-agent", "agent", "客服坐席",
                AppUserService.hash(DEMO_KEY_AGENT), PasswordHasher.hash(DEMO_KEY_AGENT),
                Role.AGENT, "team-ops", true, now));
        repository.save(new AppUserEntity("u-viewer", "viewer", "只读运营",
                AppUserService.hash(DEMO_KEY_VIEWER), PasswordHasher.hash(DEMO_KEY_VIEWER),
                Role.VIEWER, "team-ops", true, now));
        log.warn("[identity] 已灌入演示运营人员 admin/approver/agent/viewer(固定 demo key,仅限演示环境)");
    }
}
