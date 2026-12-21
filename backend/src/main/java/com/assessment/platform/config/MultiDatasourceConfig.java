package com.assessment.platform.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.autoconfigure.orm.jpa.EntityManagerFactoryBuilderCustomizer;
import org.springframework.boot.autoconfigure.transaction.TransactionManagerCustomizers;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
public class MultiDatasourceConfig {

    @Bean
    @Primary
    @ConfigurationProperties("spring.datasource")
    public DataSourceProperties primaryDataSourceProperties() {
        return new DataSourceProperties();
    }

    @Bean(name = "dataSource")
    @Primary
    @ConfigurationProperties("spring.datasource.hikari")
    public HikariDataSource dataSource(
            @Qualifier("primaryDataSourceProperties") DataSourceProperties properties) {
        return properties.initializeDataSourceBuilder()
                .type(HikariDataSource.class)
                .build();
    }

    @Bean(name = "jdbcTemplate")
    @Primary
    public JdbcTemplate jdbcTemplate(@Qualifier("dataSource") DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    @Bean(name = "transactionManager")
    @Primary
    public PlatformTransactionManager transactionManager(
            EntityManagerFactory entityManagerFactory,
            ObjectProvider<TransactionManagerCustomizers> customizers) {
        JpaTransactionManager transactionManager = new JpaTransactionManager(entityManagerFactory);
        customizers.ifAvailable(customizer -> customizer.customize(transactionManager));
        return transactionManager;
    }

    @Bean
    EntityManagerFactoryBuilderCustomizer noopEntityManagerCustomizer() {
        return builder -> {
            // Keeps Spring Boot JPA auto-configuration bound strictly to @Primary dataSource.
        };
    }

    @Bean(name = "facultyDataSource")
    @ConditionalOnProperty(prefix = "app.datasource.triple-pool", name = "enabled", havingValue = "true")
    public HikariDataSource facultyDataSource(
            TripleDatasourceProperties properties,
            @Qualifier("primaryDataSourceProperties") DataSourceProperties primaryProperties) {
        TripleDatasourceProperties.PoolConfig config = properties.getFaculty();
        validateRolePool("faculty", config, primaryProperties.getUsername(), properties.getStudent().getUsername());
        return buildPool("learnforge-faculty-pool", config);
    }

    @Bean(name = "facultyJdbcTemplate")
    @ConditionalOnProperty(prefix = "app.datasource.triple-pool", name = "enabled", havingValue = "true")
    public JdbcTemplate facultyJdbcTemplate(@Qualifier("facultyDataSource") DataSource facultyDataSource) {
        return new JdbcTemplate(facultyDataSource);
    }

    @Bean(name = "facultyTransactionManager")
    @ConditionalOnProperty(prefix = "app.datasource.triple-pool", name = "enabled", havingValue = "true")
    public PlatformTransactionManager facultyTransactionManager(
            @Qualifier("facultyDataSource") DataSource facultyDataSource) {
        return new DataSourceTransactionManager(facultyDataSource);
    }

    @Bean(name = "studentDataSource")
    @ConditionalOnProperty(prefix = "app.datasource.triple-pool", name = "enabled", havingValue = "true")
    public HikariDataSource studentDataSource(
            TripleDatasourceProperties properties,
            @Qualifier("primaryDataSourceProperties") DataSourceProperties primaryProperties) {
        TripleDatasourceProperties.PoolConfig config = properties.getStudent();
        validateRolePool("student", config, primaryProperties.getUsername(), properties.getFaculty().getUsername());
        return buildPool("learnforge-student-pool", config);
    }

    @Bean(name = "studentJdbcTemplate")
    @ConditionalOnProperty(prefix = "app.datasource.triple-pool", name = "enabled", havingValue = "true")
    public JdbcTemplate studentJdbcTemplate(@Qualifier("studentDataSource") DataSource studentDataSource) {
        return new JdbcTemplate(studentDataSource);
    }

    @Bean(name = "studentTransactionManager")
    @ConditionalOnProperty(prefix = "app.datasource.triple-pool", name = "enabled", havingValue = "true")
    public PlatformTransactionManager studentTransactionManager(
            @Qualifier("studentDataSource") DataSource studentDataSource) {
        return new DataSourceTransactionManager(studentDataSource);
    }

    private static HikariDataSource buildPool(String poolName, TripleDatasourceProperties.PoolConfig config) {
        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName(poolName);
        hikari.setJdbcUrl(config.getUrl());
        hikari.setUsername(config.getUsername());
        hikari.setPassword(config.getPassword());
        hikari.setDriverClassName("org.postgresql.Driver");
        hikari.setMaximumPoolSize(Math.max(1, config.getMaximumPoolSize()));
        hikari.setMinimumIdle(Math.max(0, Math.min(config.getMinimumIdle(), hikari.getMaximumPoolSize())));
        hikari.setConnectionTimeout(Math.max(500L, config.getConnectionTimeoutMs()));
        hikari.setAutoCommit(true);
        return new HikariDataSource(hikari);
    }

    private static void validateRolePool(
            String roleLabel,
            TripleDatasourceProperties.PoolConfig config,
            String primaryUsername,
            String peerUsername) {
        if (config.getUrl() == null || config.getUrl().isBlank()) {
            throw new IllegalStateException("app.datasource." + roleLabel + ".url must not be blank");
        }
        if (config.getUsername() == null || config.getUsername().isBlank()) {
            throw new IllegalStateException("app.datasource." + roleLabel + ".username must not be blank");
        }
        if (config.getPassword() == null || config.getPassword().isBlank()) {
            throw new IllegalStateException(
                    "Missing password for app.datasource." + roleLabel + " when triple-pool is enabled");
        }
        if (Objects.equals(config.getUsername(), primaryUsername)) {
            throw new IllegalStateException(
                    "app.datasource." + roleLabel + ".username must be distinct from primary datasource user");
        }
        if (peerUsername != null && !peerUsername.isBlank() && Objects.equals(config.getUsername(), peerUsername)) {
            throw new IllegalStateException(
                    "app.datasource." + roleLabel + ".username must be distinct from sibling role datasource user");
        }
    }
}
