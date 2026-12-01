package com.example.grokbot.interfaces.http;

import com.example.grokbot.infrastructure.model.LlmSettingsCommand;
import com.example.grokbot.infrastructure.model.LlmSettingsService;
import com.example.grokbot.infrastructure.model.LlmSettingsView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Runtime LLM configuration API used by the web console. Defaults come from the configuration
 * file; updates take effect immediately and reset restores the file defaults.
 */
@RestController
@RequestMapping("/v1/settings/llm")
public class LlmSettingsController {

    private final LlmSettingsService settingsService;

    public LlmSettingsController(LlmSettingsService settingsService) {
        this.settingsService = settingsService;
    }

    @GetMapping
    public Mono<LlmSettingsView> get() {
        return Mono.just(settingsService.view());
    }

    @PutMapping
    public Mono<LlmSettingsView> update(@RequestBody LlmSettingsCommand command) {
        return settingsService.update(command);
    }

    @PostMapping("/reset")
    public Mono<LlmSettingsView> reset() {
        return settingsService.reset();
    }
}
