package com.campushub.modules.auth;

import com.campushub.common.enums.Role;
import com.campushub.common.enums.UserStatus;
import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.modules.auth.service.GoogleTokenVerifier;
import com.campushub.modules.auth.service.GoogleTokenVerifier.GoogleUserInfo;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:google-auth-it;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=3000")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class GoogleAuthIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private GoogleTokenVerifier googleTokenVerifier;

    @Autowired
    private CacheManager cacheManager;

    @BeforeEach
    void resetRateLimit() {
        cacheManager.getCache("rateLimitLogin").clear();
    }

    @Test
    void loginWithGoogle_newUser_provisionsActiveGoogleAccountAndIssuesTokens() throws Exception {
        when(googleTokenVerifier.verify("valid-new-user-token"))
                .thenReturn(new GoogleUserInfo("sub-new-001", "minh.k65@gmail.com", "Tran Quang Minh", true));

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"valid-new-user-token\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("refresh_token=")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("HttpOnly")))
                .andReturn();

        JsonNode body = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String accessToken = body.get("accessToken").asText();

        User created = userRepository.findByGoogleSub("sub-new-001").orElseThrow();
        assertEquals("minh.k65@gmail.com", created.getEmail());
        assertEquals("Tran Quang Minh", created.getFullName());
        assertEquals("GOOGLE", created.getAuthProvider());
        assertEquals(UserStatus.ACTIVE, created.getStatus());
        assertEquals(Role.USER, created.getRole());

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("minh.k65@gmail.com"))
                .andExpect(jsonPath("$.fullName").value("Tran Quang Minh"))
                .andExpect(jsonPath("$.authProvider").value("GOOGLE"));
    }

    @Test
    void loginWithGoogle_existingPendingLocalAccount_doesNotLinkOrActivateUser() throws Exception {
        User pending = new User();
        pending.setUsername("local_pending_sv");
        pending.setEmail("pending.sv@gmail.com");
        pending.setFullName("Le Thi Hoa");
        pending.setPasswordHash(passwordEncoder.encode("Secret123!"));
        pending.setRole(Role.USER);
        pending.setStatus(UserStatus.PENDING);
        userRepository.saveAndFlush(pending);

        when(googleTokenVerifier.verify("valid-link-token"))
                .thenReturn(new GoogleUserInfo("sub-link-002", "pending.sv@gmail.com", "Le Thi Hoa", true));

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"valid-link-token\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("GOOGLE_ACCOUNT_LINK_REQUIRED"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

        User linked = userRepository.findByUsername("local_pending_sv").orElseThrow();
        assertEquals(UserStatus.PENDING, linked.getStatus());
        assertNull(linked.getGoogleSub());
        assertTrue(passwordEncoder.matches("Secret123!", linked.getPasswordHash()));
    }

    @Test
    void loginWithGoogle_lockedAccount_returns403UserLocked() throws Exception {
        User locked = new User();
        locked.setUsername("locked_sv");
        locked.setEmail("locked.sv@gmail.com");
        locked.setFullName("Locked Student");
        locked.setPasswordHash(passwordEncoder.encode("Secret123!"));
        locked.setRole(Role.USER);
        locked.setStatus(UserStatus.LOCKED);
        userRepository.saveAndFlush(locked);

        when(googleTokenVerifier.verify("valid-locked-token"))
                .thenReturn(new GoogleUserInfo("sub-locked-003", "locked.sv@gmail.com", "Locked Student", true));

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"valid-locked-token\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("USER_LOCKED"));
    }

    @Test
    void loginWithGoogle_invalidToken_returns401InvalidGoogleToken() throws Exception {
        when(googleTokenVerifier.verify("forged-token"))
                .thenThrow(new AppException(ErrorCode.INVALID_GOOGLE_TOKEN));

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"forged-token\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("INVALID_GOOGLE_TOKEN"));
    }

    @Test
    void loginWithGoogle_differentSubjectWithSameEmail_doesNotIssueTokens() throws Exception {
        User existing = createGoogleUser("linked_sv", "linked@gmail.com", "original-sub");
        when(googleTokenVerifier.verify("different-subject-token"))
                .thenReturn(new GoogleUserInfo("different-sub", existing.getEmail(), "Other Person", true));

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"different-subject-token\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("GOOGLE_ACCOUNT_LINK_REQUIRED"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

        assertEquals("original-sub", userRepository.findById(existing.getId()).orElseThrow().getGoogleSub());
    }

    @Test
    void loginWithGoogle_existingSubject_preservesAccountWhenGoogleEmailChanges() throws Exception {
        User existing = createGoogleUser("returning_sv", "old@gmail.com", "stable-sub");
        long userCount = userRepository.count();
        when(googleTokenVerifier.verify("returning-token"))
                .thenReturn(new GoogleUserInfo("stable-sub", "new@gmail.com", "New Name", true));

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"returning-token\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());

        assertEquals(userCount, userRepository.count());
        assertEquals("old@gmail.com", userRepository.findById(existing.getId()).orElseThrow().getEmail());
    }

    @Test
    void loginWithGoogle_unverifiedIdentity_doesNotProvisionAccount() throws Exception {
        when(googleTokenVerifier.verify("unverified-token"))
                .thenReturn(new GoogleUserInfo("unverified-sub", "unverified@gmail.com", "Student", false));

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"unverified-token\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

        assertTrue(userRepository.findByGoogleSub("unverified-sub").isEmpty());
    }

    @Test
    void loginWithGoogle_oversizedToken_rejectedBeforeVerification() throws Exception {
        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of("idToken", "a".repeat(16385)))))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(googleTokenVerifier);
    }

    private User createGoogleUser(String username, String email, String sub) {
        User user = new User();
        user.setUsername(username);
        user.setEmail(email);
        user.setFullName("Student");
        user.setPasswordHash(passwordEncoder.encode("Secret123!"));
        user.setRole(Role.USER);
        user.setStatus(UserStatus.ACTIVE);
        user.setAuthProvider("GOOGLE");
        user.setGoogleSub(sub);
        return userRepository.saveAndFlush(user);
    }
}
