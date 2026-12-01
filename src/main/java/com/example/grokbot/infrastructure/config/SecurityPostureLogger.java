package com.example.grokbot.infrastructure.config;

import com.example.grokbot.common.util.Texts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Emits explicit startup warnings for insecure development defaults. Open-source deployments often
 * start with the sample configuration; silently running with tenant impersonation, in-memory state
 * or a process-level sandbox would be dangerous once exposed to a network.
 */
@Component
public class SecurityPostureLogger implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SecurityPostureLogger.class);

    private final AutoBotProperties properties;

    public SecurityPostureLogger(AutoBotProperties properties) {
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (Texts.isBlank(properties.getSecurity().getApiToken())) {
            log.warn("SECURITY: grokbot.security.api-token is empty. Bearer authentication is "
                    + "DISABLED and X-User-Id is trusted for tenant selection. Set "
                    + "GROKBOT_API_TOKEN before exposing this service outside localhost.");
        } else {
            log.info("Security: API bearer authentication is enabled");
        }
        if ("memory".equalsIgnoreCase(properties.getPersistence().getMode())) {
            log.warn("SECURITY/OPS: grokbot.persistence.mode=memory. State is process-local and "
                    + "lost on restart; use Mongo for any persistent deployment.");
        }
        if ("memory".equalsIgnoreCase(properties.getCoordination().getMode())) {
            log.warn("OPS: grokbot.coordination.mode=memory. Multi-pod deployments require Redis.");
        }
        log.warn("SECURITY: the local sandbox provider is an application-level path jail, NOT a "
                + "container/microVM security boundary. Run untrusted shell/browser work only in a "
                + "hardened container or Firecracker-style provider.");
        if ("s3".equalsIgnoreCase(properties.getArtifact().getStorage())
                && Texts.isBlank(properties.getArtifact().getAccessKey())) {
            log.warn("OPS: artifact storage is S3 but no access key is configured; the SDK default "
                    + "credential chain will be used.");
        }
    }
}
