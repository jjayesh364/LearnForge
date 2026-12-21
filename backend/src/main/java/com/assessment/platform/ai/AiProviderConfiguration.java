package com.assessment.platform.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiProviderConfiguration {

    private static final Logger log = LoggerFactory.getLogger(AiProviderConfiguration.class);

    @Bean
    public AiProvider aiProvider(AiProviderProperties properties, ObjectMapper objectMapper) {
        String selected = properties.getProvider() == null ? "gemini" : properties.getProvider().trim().toLowerCase();
        if ("mock".equals(selected) || "mock_deterministic".equals(selected)) {
            log.info("Configured AI provider: {}", MockDeterministicAiProvider.PROVIDER_NAME);
            return new MockDeterministicAiProvider();
        }
        if ("gemini".equals(selected)) {
            log.info("Configured AI provider: {} ({})", GeminiAiProvider.PROVIDER_NAME, properties.getGemini());
            return new GeminiAiProvider(properties.getGemini(), objectMapper);
        }
        throw new IllegalStateException("Unsupported app.ai.provider: " + selected);
    }
}
