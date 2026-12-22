package pl.example.cvchecker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;

// DataSourceAutoConfiguration is excluded because PersistenceConfig builds the PostgreSQL
// datasource only for cvchecker.persistence=jdbc; memory-mode tests must not open a connection.
@SpringBootApplication(exclude = DataSourceAutoConfiguration.class)
@ConfigurationPropertiesScan
@EnableScheduling
public class CvCheckerBackendApplication {

	public static void main(String[] args) {
		SpringApplication.run(CvCheckerBackendApplication.class, args);
	}

}
