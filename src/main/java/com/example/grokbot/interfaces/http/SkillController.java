package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.interfaces.http.dto.DraftSkillRequest;
import com.example.grokbot.interfaces.http.dto.InstallSkillRequest;
import com.example.grokbot.skill.SkillDraftService;
import com.example.grokbot.skill.SkillInstallService;
import com.example.grokbot.skill.SkillExecutor;
import com.example.grokbot.skill.SkillParser;
import com.example.grokbot.skill.SkillRegistry;
import com.example.grokbot.skill.domain.SkillDefinition;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Skill engine API: list, get, reload and render a skill goal. */
@RestController
@RequestMapping("/v1/skills")
public class SkillController {

    private final SkillRegistry registry;
    private final SkillExecutor executor;
    private final SkillParser parser;
    private final SkillDraftService draftService;
    private final SkillInstallService installService;

    public SkillController(SkillRegistry registry, SkillExecutor executor, SkillParser parser,
            SkillDraftService draftService, SkillInstallService installService) {
        this.registry = registry;
        this.executor = executor;
        this.parser = parser;
        this.draftService = draftService;
        this.installService = installService;
    }

    @GetMapping
    public Mono<PageResult<SkillDefinition>> list() {
        return registry.list().collectList().map(PageResult::of);
    }

    @GetMapping("/{skillId}")
    public Mono<SkillDefinition> get(@PathVariable String skillId) {
        return registry.getRequired(skillId);
    }

    /** Teach by Demonstration: create a disabled, reviewable skill draft from recorded steps. */
    @PostMapping("/drafts")
    public Mono<SkillDefinition> draft(@RequestBody DraftSkillRequest request) {
        return TenantContext.userId()
                .flatMap(userId -> draftService.createDraft(request.toCommand(userId)));
    }

    /** Export a skill as Markdown + YAML front matter (editable and re-loadable). */
    @GetMapping("/{skillId}/markdown")
    public Mono<Map<String, Object>> markdown(@PathVariable String skillId) {
        return registry.getRequired(skillId)
                .map(skill -> Map.of("skillId", skill.skillId(),
                        "markdown", parser.renderMarkdown(skill)));
    }

    /**
     * Install a third-party skill from Markdown + YAML front matter. The document is validated,
     * written to the managed skills directory and registered immediately.
     */
    @PostMapping("/install")
    public Mono<SkillDefinition> install(@RequestBody InstallSkillRequest request) {
        String markdown = request == null ? null : request.markdown();
        return installService.install(markdown);
    }

    /** Skills installed through the API (not builtin/classpath skills). */
    @GetMapping("/installed")
    public Mono<PageResult<SkillInstallService.InstalledSkill>> installed() {
        return installService.installed().collectList().map(PageResult::of);
    }

    /** Remove an installed skill file and unregister it. Builtin skills cannot be deleted. */
    @DeleteMapping("/{skillId}")
    public Mono<Map<String, Object>> uninstall(@PathVariable String skillId) {
        return installService.uninstall(skillId)
                .map(id -> Map.of("skillId", id, "deleted", true));
    }

    @PostMapping("/reload")
    public Mono<Map<String, Object>> reload() {
        return registry.reload().map(count -> Map.of("loaded", count));
    }

    @PostMapping("/{skillId}/render")
    public Mono<SkillExecutor.SkillExecutionResult> render(@PathVariable String skillId,
            @RequestBody(required = false) Map<String, Object> input) {
        return Mono.justOrEmpty(input)
                .defaultIfEmpty(Map.of())
                .flatMap(body -> executor.execute(new SkillExecutor.SkillExecutionCommand(
                        null, null, skillId, null, body)));
    }
}