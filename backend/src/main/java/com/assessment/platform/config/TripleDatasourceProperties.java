package com.assessment.platform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.datasource")
public class TripleDatasourceProperties {

    private TriplePool triplePool = new TriplePool();
    private PoolConfig faculty = new PoolConfig();
    private PoolConfig student = new PoolConfig();

    public TriplePool getTriplePool() {
        return triplePool;
    }

    public void setTriplePool(TriplePool triplePool) {
        this.triplePool = triplePool == null ? new TriplePool() : triplePool;
    }

    public PoolConfig getFaculty() {
        return faculty;
    }

    public void setFaculty(PoolConfig faculty) {
        this.faculty = faculty == null ? new PoolConfig() : faculty;
    }

    public PoolConfig getStudent() {
        return student;
    }

    public void setStudent(PoolConfig student) {
        this.student = student == null ? new PoolConfig() : student;
    }

    public static class TriplePool {
        private boolean enabled = true;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }

    public static class PoolConfig {
        private String url;
        private String username;
        private String password;
        private int maximumPoolSize = 10;
        private int minimumIdle = 2;
        private long connectionTimeoutMs = 5_000L;

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public int getMaximumPoolSize() {
            return maximumPoolSize;
        }

        public void setMaximumPoolSize(int maximumPoolSize) {
            this.maximumPoolSize = maximumPoolSize;
        }

        public int getMinimumIdle() {
            return minimumIdle;
        }

        public void setMinimumIdle(int minimumIdle) {
            this.minimumIdle = minimumIdle;
        }

        public long getConnectionTimeoutMs() {
            return connectionTimeoutMs;
        }

        public void setConnectionTimeoutMs(long connectionTimeoutMs) {
            this.connectionTimeoutMs = connectionTimeoutMs;
        }

        @Override
        public String toString() {
            return "PoolConfig{"
                    + "url='" + url + '\''
                    + ", username='" + username + '\''
                    + ", maximumPoolSize=" + maximumPoolSize
                    + ", minimumIdle=" + minimumIdle
                    + ", connectionTimeoutMs=" + connectionTimeoutMs
                    + '}';
        }
    }
}
