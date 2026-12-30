package com.assessment.platform.execution;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for OnlineCompiler.io Java 25 execution integration.
 * Disabled by default ({@code app.onlinecompiler.enabled=false}).
 */
@ConfigurationProperties(prefix = "app.onlinecompiler")
public class OnlineCompilerProperties {

    public static final int MAX_PROVIDER_TIME_LIMIT_SECONDS = 30;
    public static final int DEFAULT_FREE_PLAN_MEMORY_MB = 512;
    public static final int DEFAULT_FREE_PLAN_MAX_TESTS = 32;
    public static final int DEFAULT_FREE_PLAN_MAX_CONCURRENCY = 4;

    private boolean enabled = false;
    private String apiKey = "";
    private String baseUrl = "https://api.onlinecompiler.io";
    private String compiler = "openjdk-25";
    private int connectTimeoutSeconds = 5;
    private int timeoutSeconds = 40;
    private int executionTimeLimitSeconds = 10;
    private int memoryLimitMb = DEFAULT_FREE_PLAN_MEMORY_MB;
    private int maxTestsPerRequest = DEFAULT_FREE_PLAN_MAX_TESTS;
    private int maxConcurrentExecutions = DEFAULT_FREE_PLAN_MAX_CONCURRENCY;
    private int maxTransientRetries = 1;
    private int maxOutputBytes = 65_536;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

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

    public String getCompiler() {
        return compiler;
    }

    public void setCompiler(String compiler) {
        this.compiler = compiler;
    }

    public int getConnectTimeoutSeconds() {
        return connectTimeoutSeconds;
    }

    public void setConnectTimeoutSeconds(int connectTimeoutSeconds) {
        this.connectTimeoutSeconds = connectTimeoutSeconds;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public int getExecutionTimeLimitSeconds() {
        return executionTimeLimitSeconds;
    }

    public void setExecutionTimeLimitSeconds(int executionTimeLimitSeconds) {
        this.executionTimeLimitSeconds = executionTimeLimitSeconds;
    }

    public int getMemoryLimitMb() {
        return memoryLimitMb;
    }

    public void setMemoryLimitMb(int memoryLimitMb) {
        this.memoryLimitMb = memoryLimitMb;
    }

    public int getMaxTestsPerRequest() {
        return maxTestsPerRequest;
    }

    public void setMaxTestsPerRequest(int maxTestsPerRequest) {
        this.maxTestsPerRequest = maxTestsPerRequest;
    }

    public int getMaxConcurrentExecutions() {
        return maxConcurrentExecutions;
    }

    public void setMaxConcurrentExecutions(int maxConcurrentExecutions) {
        this.maxConcurrentExecutions = maxConcurrentExecutions;
    }

    public int getMaxTransientRetries() {
        return maxTransientRetries;
    }

    public void setMaxTransientRetries(int maxTransientRetries) {
        this.maxTransientRetries = maxTransientRetries;
    }

    public int getMaxOutputBytes() {
        return maxOutputBytes;
    }

    public void setMaxOutputBytes(int maxOutputBytes) {
        this.maxOutputBytes = maxOutputBytes;
    }

    /**
     * Clamps the execution time limit to [1, 30] seconds per OnlineCompiler's documented maximum.
     */
    public int resolveClampedExecutionTimeLimit(Integer overrideSeconds) {
        int requested = overrideSeconds != null ? overrideSeconds : executionTimeLimitSeconds;
        return Math.max(1, Math.min(MAX_PROVIDER_TIME_LIMIT_SECONDS, requested));
    }

    @Override
    public String toString() {
        return "OnlineCompilerProperties{"
                + "enabled=" + enabled
                + ", baseUrl='" + baseUrl + '\''
                + ", compiler='" + compiler + '\''
                + ", timeoutSeconds=" + timeoutSeconds
                + ", executionTimeLimitSeconds=" + executionTimeLimitSeconds
                + ", memoryLimitMb=" + memoryLimitMb
                + ", apiKeyConfigured=" + (apiKey != null && !apiKey.isBlank())
                + '}';
    }
}
