package pl.example.cvchecker.config;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

/**
 * PostgreSQL {@link DataSource} for the analysis and skill-gap stores (docs/API.md §8/§9).
 *
 * <p>Selected for the default {@code cvchecker.persistence=jdbc}; {@code =memory} keeps the
 * volatile in-memory repositories used by tests and needs no database. Boot's own
 * {@code DataSourceAutoConfiguration} is excluded in {@code CvCheckerBackendApplication} so a
 * memory-mode context never tries to open a connection, and this bean is the only datasource.
 *
 * <p>The URL/credentials come from {@code spring.datasource.*} (env: {@code DB_URL},
 * {@code DB_USERNAME}, {@code DB_PASSWORD}). On AWS they point at Amazon RDS for PostgreSQL; locally
 * the {@code postgres} service in {@code docker-compose.yml} provides the same database.
 */
@Configuration
@ConditionalOnProperty(name = "cvchecker.persistence", havingValue = "jdbc", matchIfMissing = true)
public class PersistenceConfig {

    @Bean
    public DataSource dataSource(@Value("${spring.datasource.url}") String url,
            @Value("${spring.datasource.username}") String username,
            @Value("${spring.datasource.password}") String password,
            @Value("${spring.datasource.hikari.maximum-pool-size:5}") int maximumPoolSize) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password);
        config.setMaximumPoolSize(maximumPoolSize);
        config.setPoolName("cvchecker-pool");
        return new HikariDataSource(config);
    }

    @Bean
    public JdbcTemplate jdbcTemplate(DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    @Bean
    public DataSourceTransactionManager transactionManager(DataSource dataSource) {
        return new DataSourceTransactionManager(dataSource);
    }
}
