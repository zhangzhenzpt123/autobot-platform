package com.example.grokbot.deepseek;

import com.example.grokbot.chat.domain.DeepSeekChatOptions;
import java.util.List;
import reactor.core.publisher.Mono;

/** Enriches a chat prompt with DeepSeek web search / URL reading and optional safety pre-check. */
public interface DeepSeekResearchService {

    /** Heuristic: news / freshness / explicit search requests should use live web data. */
    static boolean looksLikeResearch(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String value = text.toLowerCase(java.util.Locale.ROOT);
        for (String keyword : java.util.List.of("新闻", "热点", "最新", "最近", "今日", "实时",
                "联网", "搜索", "查询", "报道", "资讯", "动态",
                "news", "latest", "today", "recent", "search", "headline", "trend", "web")) {
            if (value.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    Mono<Enrichment> enrich(String text, DeepSeekChatOptions options);

    record Source(String title, String url, String snippet) {
    }

    record Enrichment(String prompt, List<Source> sources, boolean safetyChecked) {
        public Enrichment {
            sources = sources == null ? List.of() : List.copyOf(sources);
        }

        public static Enrichment plain(String prompt) {
            return new Enrichment(prompt, List.of(), false);
        }
    }
}
