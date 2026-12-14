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
 * 分诊离线评测:固定用例集 → product/type/urgency,准确率低于阈值即构建失败。
 *
 * <p>offline profile 使用脚本化模型桩,评测的是「Prompt + 解析 + 兜底」流水线的确定性;
 * 真实模型效果需另跑 live 评测(成本/样本独立管理)。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-triage-eval;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-triage-eval-vector-store.json"
})
@ActiveProfiles("offline")
class TriageEvalTest {

    private static final double MIN_ACCURACY = 0.90;
    private static final String EVAL_SET = "/eval/triage-eval.jsonl";

    @Autowired
    private TriageAgent triageAgent;

    @Test
    void triageAccuracyMeetsBaseline() throws Exception {
        List<EvalCase> cases = loadCases();
        assertThat(cases).as("评测用例数").hasSizeGreaterThanOrEqualTo(10);

        int hit = 0;
        for (EvalCase c : cases) {
            Map<String, Object> actual = triageAgent.classify(c.query());
            boolean matched = c.type().equals(actual.get("type"))
                    && c.urgency().equals(actual.get("urgency"))
                    && (c.product() == null || c.product().equals(actual.get("product")));
            if (matched) {
                hit++;
            } else {
                System.out.printf("[triage-eval] MISS query=%s expected=%s/%s/%s actual=%s/%s/%s%n",
                        c.query(), c.product(), c.type(), c.urgency(),
                        actual.get("product"), actual.get("type"), actual.get("urgency"));
            }
        }
        double accuracy = hit / (double) cases.size();
        System.out.printf("[triage-eval] accuracy=%.3f (%d/%d)%n", accuracy, hit, cases.size());
        assertThat(accuracy).as("triage accuracy").isGreaterThanOrEqualTo(MIN_ACCURACY);
    }

    private List<EvalCase> loadCases() throws Exception {
        InputStream in = getClass().getResourceAsStream(EVAL_SET);
        assertThat(in).as("分诊评测集").isNotNull();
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
                cases.add(new EvalCase(node.get("query").asText(),
                        node.hasNonNull("product") ? node.get("product").asText() : null,
                        node.get("type").asText(),
                        node.get("urgency").asText()));
            }
        }
        return cases;
    }

    private record EvalCase(String query, String product, String type, String urgency) {
    }
}
