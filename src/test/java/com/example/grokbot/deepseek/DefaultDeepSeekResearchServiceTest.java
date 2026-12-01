package com.example.grokbot.deepseek;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.grokbot.chat.domain.DeepSeekChatOptions;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.deepseek.DeepSeekAppModels.AsrResponse;
import com.example.grokbot.deepseek.DeepSeekAppModels.FetchRequest;
import com.example.grokbot.deepseek.DeepSeekAppModels.FetchResponse;
import com.example.grokbot.deepseek.DeepSeekAppModels.FileInfo;
import com.example.grokbot.deepseek.DeepSeekAppModels.OcrResponse;
import com.example.grokbot.deepseek.DeepSeekAppModels.SafetyResult;
import com.example.grokbot.deepseek.DeepSeekAppModels.SearchRequest;
import com.example.grokbot.deepseek.DeepSeekAppModels.SearchResponse;
import com.example.grokbot.deepseek.DeepSeekAppModels.SearchResult;
import com.example.grokbot.deepseek.DeepSeekAppModels.Status;
import com.example.grokbot.deepseek.DeepSeekAppModels.TtsRequest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class DefaultDeepSeekResearchServiceTest {

    @Test
    void enrichesPromptWithSearchAndFetchedUrl() {
        DeepSeekApplicationClient client = new FakeClient(true) {
            @Override
            public Mono<SearchResponse> search(SearchRequest request) {
                return Mono.just(new SearchResponse(List.of(
                        new SearchResult(2.1, "搜索结果标题", "https://example.com/a",
                                "摘要", "长摘要内容", "", "Example", "", "2026-11-01", 3))));
            }

            @Override
            public Mono<FetchResponse> fetch(FetchRequest request) {
                return Mono.just(new FetchResponse("页面标题", "# 网页正文\n\n这是抓取的内容。"));
            }
        };
        var service = new DefaultDeepSeekResearchService(client);
        var result = service.enrich("请总结 https://example.com/article 并搜索最新资料",
                new DeepSeekChatOptions(true, true, false)).block();
        assertThat(result).isNotNull();
        assertThat(result.prompt()).contains("DeepSeek 联网搜索结果").contains("搜索结果标题")
                .contains("DeepSeek 网页阅读").contains("页面标题").contains("这是抓取的内容");
        assertThat(result.sources()).hasSizeGreaterThanOrEqualTo(2);
        assertThat(result.safetyChecked()).isFalse();
    }

    @Test
    void detectsNewsAndSearchIntentsForAutoWebSearch() {
        assertThat(DeepSeekResearchService.looksLikeResearch("查询最近 AI 热点新闻")).isTrue();
        assertThat(DeepSeekResearchService.looksLikeResearch("最新大模型发布动态")).isTrue();
        assertThat(DeepSeekResearchService.looksLikeResearch("What is the latest AI news?")).isTrue();
        assertThat(DeepSeekResearchService.looksLikeResearch("生成一份产品发布说明 HTML")).isFalse();
        assertThat(DeepSeekResearchService.looksLikeResearch("把这段文字改成更正式的语气")).isFalse();
    }

    @Test
    void safetyRefusalStopsPipeline() {
        DeepSeekApplicationClient client = new FakeClient(false) {
            @Override
            public Mono<SafetyResult> safetyCheck(String text) {
                return Mono.just(new SafetyResult(false, "输入内容未通过安全审核", "deepseek-flash",
                        Map.of()));
            }
        };
        var service = new DefaultDeepSeekResearchService(client);
        assertThatThrownBy(() -> service.enrich("风险文本",
                new DeepSeekChatOptions(false, false, true)).block())
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("内容安全审核未通过");
    }

    private abstract static class FakeClient implements DeepSeekApplicationClient {
        private final boolean allowed;

        private FakeClient(boolean allowed) {
            this.allowed = allowed;
        }

        @Override
        public Status status() {
            return new Status(true, "deepseek", "https://api.deepseek.com", "deepseek-flash",
                    List.of("web_search"));
        }

        @Override
        public Mono<SearchResponse> search(SearchRequest request) {
            return Mono.just(new SearchResponse(List.of()));
        }

        @Override
        public Mono<FetchResponse> fetch(FetchRequest request) {
            return Mono.just(new FetchResponse("", ""));
        }

        @Override
        public Mono<AsrResponse> transcribe(String fileName, byte[] audio) {
            return Mono.empty();
        }

        @Override
        public Mono<byte[]> synthesize(TtsRequest request) {
            return Mono.empty();
        }

        @Override
        public Mono<OcrResponse> ocr(String fileName, byte[] content, String purpose) {
            return Mono.empty();
        }

        @Override
        public Mono<FileInfo> uploadFile(String fileName, byte[] content, String purpose) {
            return Mono.empty();
        }

        @Override
        public Mono<SafetyResult> safetyCheck(String text) {
            return Mono.just(new SafetyResult(allowed, allowed ? "通过" : "拒绝", "deepseek-flash",
                    Map.of()));
        }
    }
}
