package ru.vzljot.platform.identity;

import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class BootstrapAdminRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(BootstrapAdminRunner.class);
    private final BootstrapAdminProperties properties;
    private final IdentityRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;
    private final PasswordPolicy passwordPolicy;

    BootstrapAdminRunner(BootstrapAdminProperties properties, IdentityRepository repository,
                         PasswordEncoder passwordEncoder, Clock clock, PasswordPolicy passwordPolicy) {
        this.properties = properties;
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
        this.passwordPolicy = passwordPolicy;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!properties.enabled() || repository.userExists()) {
            return;
        }
        passwordPolicy.validate(properties.password());
        repository.createBootstrapAdmin(UUID.randomUUID(), properties.username(), properties.displayName(),
                passwordEncoder.encode(properties.password()), clock.instant());
        log.warn("Created the one-time bootstrap administrator '{}'; password change is required", properties.username());
    }
}
