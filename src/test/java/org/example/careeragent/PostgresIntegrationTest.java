package org.example.careeragent;

import java.util.List;
import org.example.careeragent.profile.ProfileRepository;
import org.example.careeragent.profile.ProfileService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.*;
import static org.example.careeragent.profile.ProfileModels.*;

@SpringBootTest(properties = "career.ai.enabled=false")
@Testcontainers(disabledWithoutDocker = true)
class PostgresIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired ProfileRepository profiles;
    @Autowired ProfileService service;

    @Test
    void migrationsAndProfilePersistenceWorkOnPostgresql() {
        var initial = profiles.create();
        var edited = service.edit(initial.id(), new UpdateRequest(0,
                new ProfileData("Системный аналитик", "", List.of(), List.of(), List.of())));
        var confirmed = service.confirm(initial.id(), new RevisionRequest(edited.revision()));
        assertThat(profiles.get(initial.id()).confirmed()).isTrue();
        assertThat(confirmed.profile().goal()).isEqualTo("Системный аналитик");
    }
}
