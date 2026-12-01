package com.example.grokbot.approval;

import com.example.grokbot.approval.policy.PolicySettings;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the approval module's non-annotated collaborators. */
@Configuration
public class ApprovalConfiguration {

    @Bean
    public PolicySettings policySettings(AutoBotProperties properties) {
        return PolicySettings.from(properties);
    }
}
