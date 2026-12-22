package com.dolphin.ticket.agent;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Prompt 契约与版本门禁:
 * <ul>
 *   <li>manifest 中每个 Prompt 的 active 版本文件必须存在且非空;</li>
 *   <li>关键约束(高危取值、PROPOSAL/VERDICT 契约行、不得越权承诺)不能从 Prompt 中消失;</li>
 *   <li>配置了不存在的版本时加载器启动即失败,不允许静默回退旧文件。</li>
 * </ul>
 */
class PromptContractTest {

    private static final Map<String, String[]> REQUIRED_TOKENS = Map.of(
            "triage", new String[]{"product", "type", "urgency", "高危", "超范围"},
            "diagnosis", new String[]{"PROPOSAL:", "根因", "不要凭空编造"},
            "kb-answer", new String[]{"片段", "不要编造"},
            "reply", new String[]{"未审批", "不得承诺", "不要编造"},
            "quality", new String[]{"VERDICT:PASS", "VERDICT:REJECT", "合规"},
            "planning-plan", new String[]{"JSON", "tool", "只读"},
            "planning-observe", new String[]{"enoughEvidence", "replan", "不要编造"},
            "planning-synthesize", new String[]{"PROPOSAL:", "证据不足", "根因"});

    private final PromptLoader loader = new PromptLoader(new PromptProperties());

    @Test
    void manifestCoversAllPromptsAndVersionsExist() {
        assertThat(loader.manifest().keySet())
                .containsExactlyInAnyOrder("triage", "diagnosis", "kb-answer", "reply", "quality",
                        "planning-plan", "planning-observe", "planning-synthesize");
        assertThat(loader.activeVersions().values()).allMatch(v -> v.matches("v\\d+"));

        loader.manifest().keySet().forEach(id -> {
            String text = loader.load(id);
            assertThat(text).as("prompt %s", id).isNotBlank();
            assertThat(loader.activeVersion(id)).as("active version of %s", id).matches("v\\d+");
        });
    }

    @Test
    void promptsKeepTheirNonNegotiableContracts() {
        REQUIRED_TOKENS.forEach((id, tokens) -> {
            String text = loader.load(id);
            for (String token : tokens) {
                assertThat(text).as("%s must contain %s", id, token).contains(token);
            }
        });
    }

    @Test
    void legacyNameAndPlainIdResolveToSameContent() {
        assertThat(loader.load("triage.st")).isEqualTo(loader.load("triage"));
    }

    @Test
    void missingConfiguredVersionFailsFast() {
        PromptProperties properties = new PromptProperties();
        properties.setActive(Map.of("triage", "v99"));
        assertThatThrownBy(() -> new PromptLoader(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("prompts/triage/v99.st");
    }
}
