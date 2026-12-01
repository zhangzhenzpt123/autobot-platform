package com.example.grokbot.deepseek;

import com.example.grokbot.chat.domain.DeepSeekChatOptions;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deepseek.DeepSeekAppModels.FetchRequest;
import com.example.grokbot.deepseek.DeepSeekAppModels.SearchRequest;
import com.example.grokbot.deepseek.DeepSeekAppModels.SearchResult;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Default research pipeline: standalone Search/Fetch APIs, safety pre-check, citation context. */
@Service
public class DefaultDeepSeekResearchService implements DeepSeekResearchService {

    private static final Pattern URL = Pattern.compile("https?://[^\\s<>()\\[\\]{}]+");
    private static final int MAX_FETCH_URLS = 3;
    private static final int MAX_FETCH_CHARS = 7000;

    private final DeepSeekApplicationClient client;

    public DefaultDeepSeekResearchService(DeepSeekApplicationClient client) {
        this.client = client;
    }

    @Override
    public Mono<Enrichment> enrich(String text, DeepSeekChatOptions options) {
        DeepSeekChatOptions effective = options == null ? DeepSeekChatOptions.NONE : options;
        if (!effective.any()) {
            return Mono.just(Enrichment.plain(text));
        }
        Mono<Boolean> safety = effective.safetyCheck()
                ? client.safetyCheck(text).flatMap(result -> {
                    if (!result.allowed()) {
                        return Mono.error(new InvalidRequestException(
                                "内容安全审核未通过：" + result.reason()));
                    }
                    return Mono.just(true);
                })
                : Mono.just(false);
        return safety.flatMap(checked -> {
            List<Source> sources = new ArrayList<>();
            StringBuilder suffix = new StringBuilder();
            List<String> searchQueries = effective.webSearch()
                    ? searchQueries(text) : List.of();
            Mono<Void> search = Flux.fromIterable(searchQueries)
                    .concatMap(query -> client.search(new SearchRequest(query, 8,
                                    truncate(text, 128), "", false))
                            .doOnNext(response -> appendSearch(suffix, sources, response.results()))
                            .onErrorResume(error -> {
                                suffix.append("\n[搜索失败] ").append(query).append("：")
                                        .append(error.getMessage()).append('\n');
                                return Mono.empty();
                            }))
                    .then();
            return search.then(Mono.defer(() -> {
                List<String> fetchUrls = new ArrayList<>(urls(text));
                if (effective.webSearch()) {
                    for (Source source : sources) {
                        if (fetchUrls.size() >= 3) {
                            break;
                        }
                        if (source.url() != null && !fetchUrls.contains(source.url())) {
                            fetchUrls.add(source.url());
                        }
                    }
                }
                return effective.readUrl() || effective.webSearch()
                        ? appendFetched(suffix, sources, fetchUrls).then()
                        : Mono.empty();
            }))
                    .then(Mono.fromSupplier(() -> {
                        if (suffix.isEmpty()) {
                            return new Enrichment(text, sources, checked);
                        }
                        String preamble = "[DeepSeek 实时资料注入 · 获取成功]\n"
                                + "平台已通过 DeepSeek 官方联网搜索 / 网页抓取成功获取以下资料。"
                                + "信息获取已经完成，禁止再声称“无法联网 / 网络被拦截 / 未能获取实时数据”，"
                                + "也不要再调用 http.fetch 或 browser.navigate。"
                                + "请直接依据资料输出真实内容：新闻类任务需列出具体标题、发布时间（资料提供时）、"
                                + "要点与来源链接，不得用“待填充/待核实”代替已获取的资料。\n\n"
                                + "【用户原始请求】\n" + text + "\n\n"
                                + "【实时资料】\n";
                        String prompt = preamble + suffix
                                + "\n请基于以上资料完成用户请求；引用时保留来源链接。";
                        return new Enrichment(prompt, sources, checked);
                    }));
        });
    }

    private List<String> searchQueries(String text) {
        String lower = text == null ? "" : text.toLowerCase(java.util.Locale.ROOT);
        boolean news = lower.contains("新闻") || lower.contains("热点") || lower.contains("资讯")
                || lower.contains("动态") || lower.contains("最新") || lower.contains("最近")
                || lower.contains("news") || lower.contains("latest") || lower.contains("headline");
        boolean ai = lower.contains("ai") || lower.contains("人工智能") || lower.contains("大模型");
        if (news && ai) {
            return List.of("人工智能 最新 新闻", "大模型 发布 最新 新闻");
        }
        if (news) {
            return List.of("最新 新闻 热点");
        }
        return List.of(truncate(text, 128));
    }

    private boolean usefulResult(SearchResult result) {
        if (result == null || Texts.isBlank(result.url())) {
            return false;
        }
        String url = result.url().toLowerCase(java.util.Locale.ROOT);
        return !url.contains("github.com") && !url.contains("skillhub")
                && !url.contains("skill.md") && !url.contains("docs.")
                && !url.contains("/docs/");
    }

    private void appendSearch(StringBuilder suffix, List<Source> sources, List<SearchResult> results) {
        if (results == null || results.isEmpty()) {
            return;
        }
        suffix.append("[DeepSeek 联网搜索结果]\n");
        int index = 1;
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        for (SearchResult result : results) {
            if (!usefulResult(result) || !seen.add(result.url())) {
                continue;
            }
            String title = Texts.isBlank(result.title()) ? result.url() : result.title();
            String summary = Texts.isBlank(result.summary()) ? result.snippet() : result.summary();
            suffix.append(index++).append(". ").append(title)
                    .append(" - ").append(result.url()).append('\n')
                    .append("   ").append(truncate(summary, 900)).append('\n');
            sources.add(new Source(title, result.url(), truncate(summary, 240)));
        }
    }

    private Mono<Void> appendFetched(StringBuilder suffix, List<Source> sources, List<String> urls) {
        if (urls.isEmpty()) {
            return Mono.empty();
        }
        return Flux.fromIterable(urls)
                .concatMap(url -> client.fetch(new FetchRequest(url))
                        .doOnNext(page -> {
                            String title = Texts.isBlank(page.title()) ? url : page.title();
                            suffix.append("\n[DeepSeek 网页阅读] ").append(title)
                                    .append(" - ").append(url).append('\n')
                                    .append(truncate(page.content(), MAX_FETCH_CHARS)).append('\n');
                            boolean known = sources.stream()
                                    .anyMatch(source -> url.equals(source.url()));
                            if (!known) {
                                sources.add(new Source(title, url, truncate(page.content(), 240)));
                            }
                        })
                        .onErrorResume(error -> {
                            suffix.append("\n[DeepSeek 网页阅读] ").append(url)
                                    .append(" 抓取失败：").append(error.getMessage()).append('\n');
                            return Mono.empty();
                        }))
                .then();
    }

    private List<String> urls(String text) {
        Set<String> unique = new LinkedHashSet<>();
        Matcher matcher = URL.matcher(text == null ? "" : text);
        while (matcher.find() && unique.size() < MAX_FETCH_URLS) {
            String value = matcher.group();
            while (value.endsWith(".") || value.endsWith(",") || value.endsWith(";")) {
                value = value.substring(0, value.length() - 1);
            }
            unique.add(value);
        }
        return List.copyOf(unique);
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        String cleaned = value.strip();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, Math.max(0, max - 3)) + "...";
    }
}
