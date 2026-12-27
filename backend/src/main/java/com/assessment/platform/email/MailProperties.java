package com.assessment.platform.email;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.mail")
public class MailProperties {

    private String provider = "dev-capture";
    private String fromAddress = "learnforgeteam@gmail.com";
    private String fromName = "LearnForge";
    private String publicBaseUrl = "http://localhost:5173";
    private String supportEmail = "learnforgeteam@gmail.com";
    private boolean devCaptureEnabled = true;
    private Outbox outbox = new Outbox();
    private Brevo brevo = new Brevo();

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getFromAddress() {
        return fromAddress;
    }

    public void setFromAddress(String fromAddress) {
        this.fromAddress = fromAddress;
    }

    public String getFromName() {
        return fromName;
    }

    public void setFromName(String fromName) {
        this.fromName = fromName;
    }

    public String getPublicBaseUrl() {
        return publicBaseUrl;
    }

    public void setPublicBaseUrl(String publicBaseUrl) {
        this.publicBaseUrl = publicBaseUrl;
    }

    public String getSupportEmail() {
        return supportEmail;
    }

    public void setSupportEmail(String supportEmail) {
        this.supportEmail = supportEmail;
    }

    public boolean isDevCaptureEnabled() {
        return devCaptureEnabled;
    }

    public void setDevCaptureEnabled(boolean devCaptureEnabled) {
        this.devCaptureEnabled = devCaptureEnabled;
    }

    public Outbox getOutbox() {
        return outbox;
    }

    public void setOutbox(Outbox outbox) {
        this.outbox = outbox;
    }

    public Brevo getBrevo() {
        return brevo;
    }

    public void setBrevo(Brevo brevo) {
        this.brevo = brevo != null ? brevo : new Brevo();
    }

    public static class Outbox {
        private boolean enabled = true;
        private long pollIntervalMs = 5000;
        private int batchSize = 20;
        private int maxAttempts = 5;
        private long baseBackoffSeconds = 30;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public long getPollIntervalMs() {
            return pollIntervalMs;
        }

        public void setPollIntervalMs(long pollIntervalMs) {
            this.pollIntervalMs = pollIntervalMs;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public long getBaseBackoffSeconds() {
            return baseBackoffSeconds;
        }

        public void setBaseBackoffSeconds(long baseBackoffSeconds) {
            this.baseBackoffSeconds = baseBackoffSeconds;
        }
    }

    public static class Brevo {
        private String apiKey = "";
        private String baseUrl = "https://api.brevo.com";
        private int connectTimeoutMs = 5000;
        private int requestTimeoutMs = 10000;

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
    }
}
