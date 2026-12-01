package com.example.grokbot.interfaces.http.dto;

import com.example.grokbot.brain.BrainService;
import java.util.List;

/** Request for the Brain Bot to coordinate a task (default when no specific bot is selected). */
public record CreateBrainRunRequest(
        String prompt,
        String title,
        String mode,
        String aggregationFormat,
        List<String> formats,
        List<String> attachmentIds,
        String knowledgeBaseId) {

    public CreateBrainRunRequest {
        formats = formats == null ? List.of() : List.copyOf(formats);
        attachmentIds = attachmentIds == null ? List.of() : List.copyOf(attachmentIds);
    }

    public CreateBrainRunRequest(String prompt, String title, String mode,
            String aggregationFormat, List<String> formats) {
        this(prompt, title, mode, aggregationFormat, formats, List.of(), null);
    }

    public CreateBrainRunRequest(String prompt, String title, String mode,
            String aggregationFormat, List<String> formats, List<String> attachmentIds) {
        this(prompt, title, mode, aggregationFormat, formats, attachmentIds, null);
    }

    public BrainService.BrainCommand toCommand() {
        return new BrainService.BrainCommand(prompt, title, mode, aggregationFormat, formats,
                attachmentIds, knowledgeBaseId);
    }
}
