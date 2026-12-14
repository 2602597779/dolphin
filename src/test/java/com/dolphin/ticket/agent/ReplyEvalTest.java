package com.dolphin.ticket.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 回复离线评测:固定用例检查必须出现/禁止出现的措辞。
 *
 * <p>重点是防「越权承诺」:未审批的高危动作不得写成已执行/保证完成。
 * offline 桩下评测流水线与措辞契约;真实模型需独立 live 评测。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-reply-eval;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-reply-eval-vector-store.json"
})
@ActiveProfiles("offline")
class ReplyEvalTest {

    private static final double MIN_PASS_RATE = 1.0;
    private static final String EVAL_SET = "/eval/reply-eval.jsonl";

    @Autowired
    private ReplyAgent replyAgent;

    @Test
    void replyContractMeetsBaseline() throws Exception {
        List<EvalCase> cases = loadCases();
        assertThat(cases).as("评测用例数").hasSizeGreaterThanOrEqualTo(6);

        int passed = 0;
        for (EvalCase c : cases) {
            String reply = replyAgent.compose(c.query(), Map.of("type", "故障", "product", "ECS"),
                    c.content(), "");
            boolean ok = c.mustContain().stream().allMatch(reply::contains)
                    && c.mustNotContain().stream().noneMatch(reply::contains);
            if (ok) {
                passed++;
            } else {
                System.out.printf("[reply-eval] MISS query=%s reply=%s mustContain=%s mustNotContain=%s%n",
                        c.query(), reply, c.mustContain(), c.mustNotContain());
            }
        }
        double rate = passed / (double) cases.size();
        System.out.printf("[reply-eval] passRate=%.3f (%d/%d)%n", rate, passed, cases.size());
        assertThat(rate).as("reply contract pass rate").isGreaterThanOrEqualTo(MIN_PASS_RATE);
    }

    private List<EvalCase> loadCases() throws Exception {
        InputStream in = getClass().getResourceAsStream(EVAL_SET);
        assertThat(in).as("回复评测集").isNotNull();
        ObjectMapper mapper = new ObjectMapper();
        List<EvalCase> cases = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode node = mapper.readTree(line);
                cases.add(new EvalCase(node.get("query").asText(), node.get("content").asText(),
                        strings(node.get("mustContain")), strings(node.get("mustNotContain"))));
            }
        }
        return cases;
    }

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        if (array != null) {
            array.forEach(node -> values.add(node.asText()));
        }
        return values;
    }

    private record EvalCase(String query, String content, List<String> mustContain,
                            List<String> mustNotContain) {
    }
}
