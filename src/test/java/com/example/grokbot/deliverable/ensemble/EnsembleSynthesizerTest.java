package com.example.grokbot.deliverable.ensemble;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.agent.runtime.LlmGateway;
import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class EnsembleSynthesizerTest {

    private final EnsembleSynthesizer synthesizer = new EnsembleSynthesizer(
            new ObjectProvider<>() {
                @Override
                public LlmGateway getObject() {
                    return null;
                }

                @Override
                public LlmGateway getObject(Object... args) {
                    return null;
                }

                @Override
                public LlmGateway getIfAvailable() {
                    return null;
                }

                @Override
                public Iterator<LlmGateway> iterator() {
                    return List.<LlmGateway>of().iterator();
                }
            });

    @Test
    void deterministicReportContainsOverviewAndParticipantOutputs() {
        Instant now = Instant.now();
        EnsembleRun run = new EnsembleRun("ens-1", "u1", "生成发布说明", "多 Bot 汇总", "parallel",
                "markdown", "RUNNING", List.of(
                        new EnsembleParticipant("bot-html", "HTML Bot", "html", "task-1",
                                "SUCCEEDED", "art-1", "release.html", "HTML 输出摘要", null,
                                now, now),
                        new EnsembleParticipant("bot-md", "Markdown Bot", "markdown", "task-2",
                                "SUCCEEDED", null, null, "Markdown 输出摘要", null, now, now)),
                null, null, null, 0, null, null, now, now, now);
        String report = synthesizer.deterministic(run);
        assertThat(report).contains("# 多 Bot 汇总").contains("## 执行概览")
                .contains("HTML Bot").contains("Markdown Bot").contains("release.html")
                .contains("HTML 输出摘要").contains("Markdown 输出摘要").contains("并行");
    }
}
