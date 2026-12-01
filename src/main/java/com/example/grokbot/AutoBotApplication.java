package com.example.grokbot;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Entry point of the Grok Bot style persistent agent platform.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class AutoBotApplication {

    public static void main(String[] args) {
        SpringApplication.run(AutoBotApplication.class, args);
    }
}
