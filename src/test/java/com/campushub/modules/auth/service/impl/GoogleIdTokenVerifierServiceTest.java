package com.campushub.modules.auth.service.impl;

import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.modules.auth.service.GoogleTokenVerifier.GoogleUserInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class GoogleIdTokenVerifierServiceTest {

    private static final String CLIENT_ID = "test-google-client-id.apps.googleusercontent.com";
    private static final String KID = "test-key-1";

    private static KeyPair rsaKeyPair;
    private static KeyPair otherKeyPair;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @BeforeAll
    static void generateKeys() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        rsaKeyPair = kpg.generateKeyPair();
        otherKeyPair = kpg.generateKeyPair();
    }

    private String signToken(Map<String, Object> header, Map<String, Object> payload, PrivateKey privateKey) throws Exception {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String h = encoder.encodeToString(OBJECT_MAPPER.writeValueAsBytes(header));
        String p = encoder.encodeToString(OBJECT_MAPPER.writeValueAsBytes(payload));
        String signingInput = h + "." + p;

        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(privateKey);
        sig.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        String s = encoder.encodeToString(sig.sign());
        return signingInput + "." + s;
    }

    private Map<String, Object> defaultHeader() {
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        header.put("kid", KID);
        return header;
    }

    private Map<String, Object> defaultPayload() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", "https://accounts.google.com");
        payload.put("aud", CLIENT_ID);
        payload.put("sub", "110248495921238986420");
        payload.put("email", "Student.Test@gmail.com");
        payload.put("email_verified", true);
        payload.put("name", "Nguyen Van A");
        payload.put("exp", Instant.now().plusSeconds(3600).getEpochSecond());
        payload.put("iat", Instant.now().getEpochSecond());
        return payload;
    }

    @Test
    void verifyWithKeys_validRs256Token_returnsNormalizedUserInfo() throws Exception {
        GoogleIdTokenVerifierService verifier = new GoogleIdTokenVerifierService(OBJECT_MAPPER, CLIENT_ID);
        String token = signToken(defaultHeader(), defaultPayload(), rsaKeyPair.getPrivate());

        GoogleUserInfo info = verifier.verifyWithKeys(token, Map.of(KID, (RSAPublicKey) rsaKeyPair.getPublic()));

        assertEquals("110248495921238986420", info.sub());
        assertEquals("student.test@gmail.com", info.email());
        assertEquals("Nguyen Van A", info.fullName());
        assertTrue(info.emailVerified());
    }

    @Test
    void verifyWithKeys_wrongSignatureKey_throwsInvalidGoogleToken() throws Exception {
        GoogleIdTokenVerifierService verifier = new GoogleIdTokenVerifierService(OBJECT_MAPPER, CLIENT_ID);
        String token = signToken(defaultHeader(), defaultPayload(), otherKeyPair.getPrivate());

        AppException ex = assertThrows(AppException.class,
                () -> verifier.verifyWithKeys(token, Map.of(KID, (RSAPublicKey) rsaKeyPair.getPublic())));
        assertEquals(ErrorCode.INVALID_GOOGLE_TOKEN, ex.getErrorCode());
    }

    @Test
    void verifyWithKeys_wrongAudience_throwsInvalidGoogleToken() throws Exception {
        GoogleIdTokenVerifierService verifier = new GoogleIdTokenVerifierService(OBJECT_MAPPER, CLIENT_ID);
        Map<String, Object> payload = defaultPayload();
        payload.put("aud", "another-client.apps.googleusercontent.com");
        String token = signToken(defaultHeader(), payload, rsaKeyPair.getPrivate());

        AppException ex = assertThrows(AppException.class,
                () -> verifier.verifyWithKeys(token, Map.of(KID, (RSAPublicKey) rsaKeyPair.getPublic())));
        assertEquals(ErrorCode.INVALID_GOOGLE_TOKEN, ex.getErrorCode());
    }

    @Test
    void verifyWithKeys_wrongIssuer_throwsInvalidGoogleToken() throws Exception {
        GoogleIdTokenVerifierService verifier = new GoogleIdTokenVerifierService(OBJECT_MAPPER, CLIENT_ID);
        Map<String, Object> payload = defaultPayload();
        payload.put("iss", "https://evil.example.com");
        String token = signToken(defaultHeader(), payload, rsaKeyPair.getPrivate());

        AppException ex = assertThrows(AppException.class,
                () -> verifier.verifyWithKeys(token, Map.of(KID, (RSAPublicKey) rsaKeyPair.getPublic())));
        assertEquals(ErrorCode.INVALID_GOOGLE_TOKEN, ex.getErrorCode());
    }

    @Test
    void verifyWithKeys_expiredToken_throwsInvalidGoogleToken() throws Exception {
        GoogleIdTokenVerifierService verifier = new GoogleIdTokenVerifierService(OBJECT_MAPPER, CLIENT_ID);
        Map<String, Object> payload = defaultPayload();
        payload.put("exp", Instant.now().minusSeconds(180).getEpochSecond());
        String token = signToken(defaultHeader(), payload, rsaKeyPair.getPrivate());

        AppException ex = assertThrows(AppException.class,
                () -> verifier.verifyWithKeys(token, Map.of(KID, (RSAPublicKey) rsaKeyPair.getPublic())));
        assertEquals(ErrorCode.INVALID_GOOGLE_TOKEN, ex.getErrorCode());
    }

    @Test
    void verifyWithKeys_unverifiedEmail_throwsInvalidGoogleToken() throws Exception {
        GoogleIdTokenVerifierService verifier = new GoogleIdTokenVerifierService(OBJECT_MAPPER, CLIENT_ID);
        Map<String, Object> payload = defaultPayload();
        payload.put("email_verified", false);
        String token = signToken(defaultHeader(), payload, rsaKeyPair.getPrivate());

        AppException ex = assertThrows(AppException.class,
                () -> verifier.verifyWithKeys(token, Map.of(KID, (RSAPublicKey) rsaKeyPair.getPublic())));
        assertEquals(ErrorCode.INVALID_GOOGLE_TOKEN, ex.getErrorCode());
    }

    @Test
    void verify_blankClientId_throwsGoogleAuthNotConfigured() {
        GoogleIdTokenVerifierService verifier = new GoogleIdTokenVerifierService(OBJECT_MAPPER, "  ");
        AppException ex = assertThrows(AppException.class, () -> verifier.verify("a.b.c"));
        assertEquals(ErrorCode.GOOGLE_AUTH_NOT_CONFIGURED, ex.getErrorCode());
    }

    static Stream<Arguments> invalidClaims() {
        return Stream.of(
                Arguments.of("azp", "another-client.apps.googleusercontent.com"),
                Arguments.of("aud", List.of(CLIENT_ID, "other-client")),
                Arguments.of("exp", "9999999999"),
                Arguments.of("exp", 1.5),
                Arguments.of("iat", Instant.now().plusSeconds(600).getEpochSecond()),
                Arguments.of("nbf", Instant.now().plusSeconds(600).getEpochSecond()),
                Arguments.of("iat", "not-a-timestamp"),
                Arguments.of("email_verified", "true"),
                Arguments.of("email", "not-an-email"),
                Arguments.of("email", "student @gmail.com"),
                Arguments.of("email", "a".repeat(100) + "@gmail.com"),
                Arguments.of("sub", 12345),
                Arguments.of("sub", " "),
                Arguments.of("sub", "s".repeat(256)));
    }

    @ParameterizedTest
    @MethodSource("invalidClaims")
    void verifyWithKeys_invalidSecurityClaims_rejected(String claim, Object value) throws Exception {
        GoogleIdTokenVerifierService verifier = new GoogleIdTokenVerifierService(OBJECT_MAPPER, CLIENT_ID);
        Map<String, Object> payload = defaultPayload();
        payload.put(claim, value);
        String token = signToken(defaultHeader(), payload, rsaKeyPair.getPrivate());

        AppException ex = assertThrows(AppException.class,
                () -> verifier.verifyWithKeys(token, Map.of(KID, (RSAPublicKey) rsaKeyPair.getPublic())));
        assertEquals(ErrorCode.INVALID_GOOGLE_TOKEN, ex.getErrorCode());
    }

    @Test
    void verifyWithKeys_multipleAudiencesWithMatchingAuthorizedParty_accepted() throws Exception {
        GoogleIdTokenVerifierService verifier = new GoogleIdTokenVerifierService(OBJECT_MAPPER, CLIENT_ID);
        Map<String, Object> payload = defaultPayload();
        payload.put("aud", List.of(CLIENT_ID, "other-client"));
        payload.put("azp", CLIENT_ID);
        String token = signToken(defaultHeader(), payload, rsaKeyPair.getPrivate());

        assertEquals("student.test@gmail.com",
                verifier.verifyWithKeys(token, Map.of(KID, (RSAPublicKey) rsaKeyPair.getPublic())).email());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a.b.c.", "a.b.c.extra", "a..c", "a.b.", "bnVsbA.b.c", "W10.b.c"})
    void verify_malformedToken_rejectedBeforeNetworkCall(String token) {
        GoogleIdTokenVerifierService verifier = new GoogleIdTokenVerifierService(OBJECT_MAPPER, CLIENT_ID);
        AppException ex = assertThrows(AppException.class, () -> verifier.verify(token));
        assertEquals(ErrorCode.INVALID_GOOGLE_TOKEN, ex.getErrorCode());
    }

    @Test
    void verifyWithKeys_nullPayload_rejectedAsAuthenticationError() throws Exception {
        GoogleIdTokenVerifierService verifier = new GoogleIdTokenVerifierService(OBJECT_MAPPER, CLIENT_ID);
        String token = signToken(defaultHeader(), null, rsaKeyPair.getPrivate());

        AppException ex = assertThrows(AppException.class,
                () -> verifier.verifyWithKeys(token, Map.of(KID, (RSAPublicKey) rsaKeyPair.getPublic())));
        assertEquals(ErrorCode.INVALID_GOOGLE_TOKEN, ex.getErrorCode());
    }
}
