package com.assessment.platform.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.ai")
public class AiProviderProperties {

    private String provider = "gemini";
    private int staleJobTimeoutSeconds = 300;
    private Gemini gemini = new Gemini();
    private RateLimit rateLimit = new RateLimit();

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public int getStaleJobTimeoutSeconds() {
        return staleJobTimeoutSeconds;
    }

    public void setStaleJobTimeoutSeconds(int staleJobTimeoutSeconds) {
        this.staleJobTimeoutSeconds = staleJobTimeoutSeconds;
    }

    public Gemini getGemini() {
        return gemini;
    }

    public void setGemini(Gemini gemini) {
        this.gemini = gemini;
    }

    public RateLimit getRateLimit() {
        return rateLimit;
    }

    public void setRateLimit(RateLimit rateLimit) {
        this.rateLimit = rateLimit;
    }

    public static class Gemini {
        private String apiKey = "";
        private String baseUrl = "https://generativelanguage.googleapis.com";
        private String model = "gemini-3.5-flash-lite";
        private int connectTimeoutMs = 5000;
        private int requestTimeoutMs = 90000;
        private int maxRetries = 4;
        private long retryBackoffMs = 2000L;
        private int maxOutputTokens = 4096;
        private double temperature = 0.2d;
        private int maxStudyMaterialPromptChars = 24_000;
        private int maxBlueprintSyllabusChars = 30_000;
        private int maxChapterSyllabusChars = 15_000;

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public int getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(int connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public int getRequestTimeoutMs() {
            return requestTimeoutMs;
        }

        public void setRequestTimeoutMs(int requestTimeoutMs) {
            this.requestTimeoutMs = requestTimeoutMs;
        }

        public int getMaxRetries() {
            return maxRetries;
        }

        public void setMaxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
        }

        public long getRetryBackoffMs() {
            return retryBackoffMs;
        }

        public void setRetryBackoffMs(long retryBackoffMs) {
            this.retryBackoffMs = retryBackoffMs;
        }

        public int getMaxOutputTokens() {
            return maxOutputTokens;
        }

        public void setMaxOutputTokens(int maxOutputTokens) {
            this.maxOutputTokens = maxOutputTokens;
        }

        public double getTemperature() {
            return temperature;
        }

        public void setTemperature(double temperature) {
            this.temperature = temperature;
        }

        public int getMaxStudyMaterialPromptChars() {
            return maxStudyMaterialPromptChars;
        }

        public void setMaxStudyMaterialPromptChars(int maxStudyMaterialPromptChars) {
            this.maxStudyMaterialPromptChars = maxStudyMaterialPromptChars;
        }

        public int getMaxBlueprintSyllabusChars() {
            return maxBlueprintSyllabusChars;
        }

        public void setMaxBlueprintSyllabusChars(int maxBlueprintSyllabusChars) {
            this.maxBlueprintSyllabusChars = maxBlueprintSyllabusChars;
        }

        public int getMaxChapterSyllabusChars() {
            return maxChapterSyllabusChars;
        }

        public void setMaxChapterSyllabusChars(int maxChapterSyllabusChars) {
            this.maxChapterSyllabusChars = maxChapterSyllabusChars;
        }

        @Override
        public String toString() {
            return "Gemini{baseUrl='" + baseUrl + "', model='" + model
                    + "', connectTimeoutMs=" + connectTimeoutMs
                    + ", requestTimeoutMs=" + requestTimeoutMs
                    + ", maxRetries=" + maxRetries
                    + ", maxOutputTokens=" + maxOutputTokens
                    + ", temperature=" + temperature
                    + ", apiKeyConfigured=" + (apiKey != null && !apiKey.isBlank()) + '}';
        }
    }

    public static class RateLimit {
        private int maxRequests = 10;
        private long windowSeconds = 60L;
        private long cooldownSeconds = 60L;
        private int maxBuckets = 2000;

        public int getMaxRequests() {
            return maxRequests;
        }

        public void setMaxRequests(int maxRequests) {
            this.maxRequests = maxRequests;
        }

        public long getWindowSeconds() {
            return windowSeconds;
        }

        public void setWindowSeconds(long windowSeconds) {
            this.windowSeconds = windowSeconds;
        }

        public long getCooldownSeconds() {
            return cooldownSeconds;
        }

        public void setCooldownSeconds(long cooldownSeconds) {
            this.cooldownSeconds = cooldownSeconds;
        }

        public int getMaxBuckets() {
            return maxBuckets;
        }

        public void setMaxBuckets(int maxBuckets) {
            this.maxBuckets = maxBuckets;
        }
    }
}
