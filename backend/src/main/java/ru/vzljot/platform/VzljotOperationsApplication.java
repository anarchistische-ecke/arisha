package ru.vzljot.platform;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@ConfigurationPropertiesScan
@EnableScheduling
public class VzljotOperationsApplication {
    public static void main(String[] args) {
        if ("true".equals(System.getenv("MIGRATION_ONLY"))) {
            org.flywaydb.core.Flyway.configure()
                    .dataSource(System.getenv("POSTGRES_URL"), System.getenv("POSTGRES_USER"),
                            System.getenv("POSTGRES_PASSWORD"))
                    .locations("classpath:db/migration")
                    .load().migrate();
            return;
        }
        SpringApplication.run(VzljotOperationsApplication.class, args);
    }
}
