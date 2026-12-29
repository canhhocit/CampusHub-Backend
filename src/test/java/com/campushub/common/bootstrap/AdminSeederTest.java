package com.campushub.common.bootstrap;

import com.campushub.common.enums.Role;
import com.campushub.modules.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.Mockito.*;

class AdminSeederTest {
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final AdminSeeder seeder = new AdminSeeder(users, encoder);
    private final String email = "test@example.test";

    private void provision(String password) throws Exception {
        ReflectionTestUtils.setField(seeder, "adminEmail", email);
        ReflectionTestUtils.setField(seeder, "adminPassword", password);
        seeder.run();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "admin123", "StrongAdminP@ssw0rd!", "  short     "})
    void ignoresMissingShortOrSamplePasswords(String password) throws Exception {
        provision(password);
        verifyNoInteractions(users, encoder);
    }

    @Test
    void createsNewAdminWithEncodedPassword() throws Exception {
        when(encoder.encode("test-only-unique")).thenReturn("encoded");
        provision("test-only-unique");
        verify(users).save(argThat(user -> email.equals(user.getEmail())
                && user.getRole() == Role.ADMIN && "encoded".equals(user.getPasswordHash())));
    }

    @Test
    void neverOverwritesExistingAccount() throws Exception {
        when(users.existsByEmail(email)).thenReturn(true);
        provision("test-only-unique");
        verify(users, never()).save(any());
        verifyNoInteractions(encoder);
    }
}
