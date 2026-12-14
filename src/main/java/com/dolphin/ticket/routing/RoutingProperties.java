package com.dolphin.ticket.routing;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 自动派单规则(前缀 {@code dolphin.routing})。
 *
 * <p>规则是静态配置而非数据库表:演示/作品集阶段用最少机制表达「按分类/产品/优先级
 * 路由到团队与处理人」。规则按声明顺序匹配,第一条命中即停止;没有命中则保持未指派,
 * 由人工池统一兜底。
 */
@Component
@ConfigurationProperties(prefix = "dolphin.routing")
public class RoutingProperties {

    /** 总开关;关闭后所有工单保持未指派 */
    private boolean enabled = true;

    private List<Rule> rules = new ArrayList<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<Rule> getRules() {
        return rules;
    }

    public void setRules(List<Rule> rules) {
        this.rules = rules == null ? new ArrayList<>() : rules;
    }

    /** 单条路由规则:字段留空表示不限制该维度 */
    public static class Rule {

        private String category;
        private String subcategory;
        private String teamId;
        private String assignee;

        public String getCategory() {
            return category;
        }

        public void setCategory(String category) {
            this.category = category;
        }

        public String getSubcategory() {
            return subcategory;
        }

        public void setSubcategory(String subcategory) {
            this.subcategory = subcategory;
        }

        public String getTeamId() {
            return teamId;
        }

        public void setTeamId(String teamId) {
            this.teamId = teamId;
        }

        public String getAssignee() {
            return assignee;
        }

        public void setAssignee(String assignee) {
            this.assignee = assignee;
        }
    }
}
