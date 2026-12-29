package com.campushub;

import com.campushub.common.enums.Role;
import com.campushub.common.enums.UserStatus;
import com.campushub.modules.identity.entity.IdentityMedia;
import com.campushub.modules.identity.repository.IdentityMediaRepository;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("test")
@SpringBootTest(properties = {
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true",
        "spring.flyway.baseline-on-migrate=false",
        "spring.flyway.clean-disabled=true"
})
@Transactional
class PostgreSqlMigrationIT extends IsolatedPostgres {

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private EntityManager entityManager;

    @Test
    void productionMigrationChainMatchesJpaMappings() {
        assertTrue(jdbc.queryForObject("select version()", String.class).startsWith("PostgreSQL"));
        flyway.validate();
        assertEquals(0, flyway.info().pending().length);
        assertTrue(flyway.info().applied().length >= 33);
        assertEquals(0, jdbc.queryForObject("select count(*) from flyway_schema_history where not success", Integer.class));
    }

    @Test
    void privateImagesRoundTripAndWithdrawalKeysAreUniquePerUser(@Autowired IdentityMediaRepository media) {
        byte[] sample = {0, 1, 2, -1, 0, 127};
        UUID id = media.saveAndFlush(new IdentityMedia("image/png", sample)).getId();
        entityManager.clear();
        IdentityMedia image = media.findById(id).orElseThrow();
        assertEquals("image/png", image.getContentType());
        assertArrayEquals(sample, image.getPayload());
        assertEquals("UNIQUE (user_id, request_id)", jdbc.queryForObject("""
                select pg_get_constraintdef(oid) from pg_constraint
                where conname = 'uq_payout_user_request' and conrelid = 'payout_requests'::regclass
                """, String.class));
    }

    @Test
    void migratedSchemaSupportsGoogleAccountRoundTripAndPessimisticLock() {
        String identifier = UUID.randomUUID().toString();
        User user = new User();
        user.setUsername("pg_" + identifier);
        user.setEmail(identifier + "@example.test");
        user.setFullName("PostgreSQL test account");
        user.setPasswordHash("test-only-not-a-login-credential");
        user.setRole(Role.USER);
        user.setStatus(UserStatus.ACTIVE);
        user.setAuthProvider("GOOGLE");
        user.setGoogleSub("pg-sub-" + identifier);
        Long id = users.saveAndFlush(user).getId();
        entityManager.clear();

        User reloaded = users.findByIdWithLock(id).orElseThrow();
        assertEquals("GOOGLE", reloaded.getAuthProvider());
        assertEquals(user.getGoogleSub(), reloaded.getGoogleSub());
        assertEquals(id, users.findByGoogleSub(user.getGoogleSub()).orElseThrow().getId());
    }
}
