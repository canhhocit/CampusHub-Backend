package com.campushub.modules.auth.service.impl;

import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.modules.auth.service.GoogleTokenVerifier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Verifies Google Identity Services ID Tokens cryptographically (RS256) against
 * Google's official JWKS endpoint with in-memory key caching and key-rotation refresh.
 */
@Service
public class GoogleIdTokenVerifierService implements GoogleTokenVerifier {

    private static final Logger log = LoggerFactory.getLogger(GoogleIdTokenVerifierService.class);
    private static final String GOOGLE_JWKS_URL = "https://www.googleapis.com/oauth2/v3/certs";
    private static final long CACHE_TTL_MS = Duration.ofHours(1).toMillis();
    private static final long MIN_FORCE_REFRESH_INTERVAL_MS = Duration.ofSeconds(60).toMillis();
    private static final long CLOCK_SKEW_SECONDS = 60L;

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String googleClientId;

    private volatile Map<String, RSAPublicKey> cachedKeys = Collections.emptyMap();
    private volatile long lastFetchedAtMs = 0L;

    @Autowired
    public GoogleIdTokenVerifierService(
            ObjectMapper objectMapper,
            @Value("${app.google.client-id:}") String googleClientId
    ) {
        this.objectMapper = objectMapper;
        this.googleClientId = googleClientId != null ? googleClientId.trim() : "";
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    @Override
    public GoogleUserInfo verify(String idToken) {
        String[] parts = parseToken(idToken);
        String kid = decodeJsonSegment(parts[0]).path("kid").asText();
        RSAPublicKey publicKey = resolvePublicKey(kid);
        if (publicKey == null) {
            throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
        }

        return verifyWithKey(parts, publicKey);
    }

    /** Package-private verification entry point for deterministic offline RSA unit tests. */
    GoogleUserInfo verifyWithKeys(String idToken, Map<String, RSAPublicKey> keys) {
        String[] parts = parseToken(idToken);
        String kid = decodeJsonSegment(parts[0]).path("kid").asText();
        RSAPublicKey key = keys != null ? keys.get(kid) : null;
        if (key == null) {
            throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
        }
        return verifyWithKey(parts, key);
    }

    private String[] parseToken(String idToken) {
        if (googleClientId.isBlank()) {
            throw new AppException(ErrorCode.GOOGLE_AUTH_NOT_CONFIGURED);
        }
        if (idToken == null || idToken.isBlank() || idToken.length() > 16384) {
            throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
        }
        String[] parts = idToken.split("\\.", -1);
        if (parts.length != 3 || parts[1].isEmpty() || parts[2].isEmpty()) {
            throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
        }
        JsonNode header = decodeJsonSegment(parts[0]);
        String alg = header.path("alg").asText("");
        String kid = header.path("kid").asText("");
        if (!"RS256".equals(alg) || !header.path("kid").isTextual() || kid.isBlank()) {
            throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
        }
        return parts;
    }

    private GoogleUserInfo verifyWithKey(String[] parts, RSAPublicKey publicKey) {
        try {
            byte[] signingInput = (parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII);
            byte[] signatureBytes = Base64.getUrlDecoder().decode(parts[2]);

            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initVerify(publicKey);
            sig.update(signingInput);
            if (!sig.verify(signatureBytes)) {
                throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
            }
        } catch (AppException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
        }

        JsonNode payload = decodeJsonSegment(parts[1]);

        String iss = payload.path("iss").asText("");
        if (!"https://accounts.google.com".equals(iss) && !"accounts.google.com".equals(iss)) {
            throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
        }

        if (!matchesAudience(payload.get("aud"), googleClientId)) {
            throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
        }

        JsonNode authorizedParty = payload.get("azp");
        if ((authorizedParty != null && !googleClientId.equals(authorizedParty.asText()))
                || (payload.path("aud").isArray() && payload.path("aud").size() > 1 && authorizedParty == null)) {
            throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
        }

        long exp = payload.path("exp").asLong(0L);
        long nowEpoch = Instant.now().getEpochSecond();
        if (!payload.path("exp").isIntegralNumber() || !payload.path("exp").canConvertToLong()
                || exp <= nowEpoch - CLOCK_SKEW_SECONDS) {
            throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
        }
        for (String claim : new String[]{"iat", "nbf"}) {
            JsonNode value = payload.get(claim);
            if (value != null && (!value.isIntegralNumber() || !value.canConvertToLong()
                    || value.asLong() > nowEpoch + CLOCK_SKEW_SECONDS)) {
                throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
            }
        }
        if (payload.has("iat") && payload.path("iat").asLong() >= exp) {
            throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
        }

        boolean emailVerified = payload.path("email_verified").asBoolean(false);
        String sub = payload.path("sub").asText("").trim();
        String email = payload.path("email").asText("").trim().toLowerCase(Locale.ROOT);
        String name = payload.path("name").asText("").trim();

        if (!payload.path("email_verified").isBoolean() || !emailVerified
                || !payload.path("sub").isTextual() || sub.isBlank() || sub.length() > 255
                || !payload.path("email").isTextual() || email.length() > 100
                || !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
            throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN, "Tài khoản Google chưa xác minh email hợp lệ.");
        }

        return new GoogleUserInfo(sub, email, name, true);
    }

    private boolean matchesAudience(JsonNode audNode, String expectedClientId) {
        if (audNode == null || audNode.isNull()) return false;
        if (audNode.isTextual()) {
            return expectedClientId.equals(audNode.asText());
        }
        if (audNode.isArray()) {
            for (JsonNode item : audNode) {
                if (item.isTextual() && expectedClientId.equals(item.asText())) {
                    return true;
                }
            }
        }
        return false;
    }

    private JsonNode decodeJsonSegment(String base64UrlSegment) {
        try {
            byte[] decoded = Base64.getUrlDecoder().decode(base64UrlSegment);
            JsonNode node = objectMapper.readTree(decoded);
            if (node == null || !node.isObject()) {
                throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
            }
            return node;
        } catch (Exception ex) {
            throw new AppException(ErrorCode.INVALID_GOOGLE_TOKEN);
        }
    }

    private RSAPublicKey resolvePublicKey(String kid) {
        long now = System.currentTimeMillis();
        if (cachedKeys.isEmpty() || (now - lastFetchedAtMs) > CACHE_TTL_MS) {
            refreshJwks(false);
        }
        RSAPublicKey key = cachedKeys.get(kid);
        if (key == null && (System.currentTimeMillis() - lastFetchedAtMs) > MIN_FORCE_REFRESH_INTERVAL_MS) {
            refreshJwks(true);
            key = cachedKeys.get(kid);
        }
        return key;
    }

    private synchronized void refreshJwks(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && !cachedKeys.isEmpty() && (now - lastFetchedAtMs) <= CACHE_TTL_MS) {
            return;
        }
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(GOOGLE_JWKS_URL))
                    .timeout(Duration.ofSeconds(5))
                    .GET()
                    .build();
            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                log.warn("Failed to fetch Google JWKS: HTTP {}", res.statusCode());
                return;
            }
            JsonNode root = objectMapper.readTree(res.body());
            JsonNode keysArray = root.get("keys");
            if (keysArray == null || !keysArray.isArray()) {
                return;
            }
            Map<String, RSAPublicKey> parsed = new HashMap<>();
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            for (JsonNode k : keysArray) {
                if (!"RSA".equals(k.path("kty").asText())) continue;
                String kid = k.path("kid").asText("");
                String n = k.path("n").asText("");
                String e = k.path("e").asText("");
                if (kid.isBlank() || n.isBlank() || e.isBlank()) continue;

                BigInteger modulus = new BigInteger(1, Base64.getUrlDecoder().decode(n));
                BigInteger exponent = new BigInteger(1, Base64.getUrlDecoder().decode(e));
                RSAPublicKey pub = (RSAPublicKey) keyFactory.generatePublic(new RSAPublicKeySpec(modulus, exponent));
                parsed.put(kid, pub);
            }
            if (!parsed.isEmpty()) {
                cachedKeys = Collections.unmodifiableMap(parsed);
                lastFetchedAtMs = System.currentTimeMillis();
            }
        } catch (Exception ex) {
            log.error("Error refreshing Google JWKS certificates: {}", ex.getMessage());
        }
    }
}
