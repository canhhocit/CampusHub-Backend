package com.campushub.modules.wallet.service;

import com.campushub.modules.wallet.dto.BankLookupResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

@Service
public class BankLookupService {

    private static final Logger log = LoggerFactory.getLogger(BankLookupService.class);

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Value("${app.bank-lookup.enabled:false}")
    private boolean enabled;

    @Value("${app.bank-lookup.base-url:https://api.bankgateway.vn}")
    private String baseUrl;

    @Value("${app.bank-lookup.api-key:}")
    private String apiKey;

    public BankLookupService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public BankLookupResponse lookupAccount(String rawBankCode, String rawAccountNumber) {
        String bankCode = rawBankCode == null ? "" : rawBankCode.trim().toUpperCase();
        String accountNumber = rawAccountNumber == null ? "" : rawAccountNumber.replaceAll("\\s+", "").trim();

        if (!enabled || apiKey == null || apiKey.isBlank()) {
            return new BankLookupResponse(
                    false,
                    null,
                    bankCode,
                    accountNumber,
                    "Chức năng tra cứu tự động chưa được bật. Bạn vẫn có thể tự nhập tên chủ tài khoản."
            );
        }

        if (bankCode.isEmpty() || accountNumber.isEmpty()) {
            return new BankLookupResponse(false, null, bankCode, accountNumber, "Thiếu mã ngân hàng hoặc số tài khoản.");
        }

        String normalizedBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String endpoint = normalizedBase + "/api/v1/lookup";

        try {
            String body = objectMapper.writeValueAsString(Map.of(
                    "bankCode", bankCode,
                    "accountNumber", accountNumber
            ));

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("X-API-Key", apiKey.trim())
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = resp.statusCode();
            String responseBody = resp.body() == null ? "" : resp.body();

            log.info("BankGateway lookup bank={} status={}", bankCode, status);

            if (status >= 200 && status < 300) {
                JsonNode root = objectMapper.readTree(responseBody);
                String accountName = extractAccountName(root);
                if (accountName != null && !accountName.isBlank()) {
                    return new BankLookupResponse(
                            true,
                            accountName.trim().toUpperCase(),
                            bankCode,
                            accountNumber,
                            "Đã xác minh tên chủ tài khoản từ ngân hàng."
                    );
                }
                return new BankLookupResponse(
                        false,
                        null,
                        bankCode,
                        accountNumber,
                        "Không tìm thấy tên chủ tài khoản phù hợp."
                );
            }

            if (status == 402) {
                return new BankLookupResponse(
                        false,
                        null,
                        bankCode,
                        accountNumber,
                        "Ví BankGateway không đủ số dư để tra cứu tự động. Bạn vẫn có thể tự nhập tay."
                );
            }
            if (status == 401 || status == 403) {
                return new BankLookupResponse(
                        false,
                        null,
                        bankCode,
                        accountNumber,
                        "API Key BankGateway chưa hợp lệ hoặc chưa được cấp quyền."
                );
            }
            if (status == 404) {
                return new BankLookupResponse(
                        false,
                        null,
                        bankCode,
                        accountNumber,
                        "Không tìm thấy tài khoản ngân hàng này."
                );
            }

            String errMsg = extractErrorMessage(responseBody);
            return new BankLookupResponse(
                    false,
                    null,
                    bankCode,
                    accountNumber,
                    errMsg != null ? errMsg : "Không thể tra cứu tự động lúc này (HTTP " + status + ")."
            );
        } catch (Exception e) {
            log.warn("BankGateway lookup failed for bank={}: {}", bankCode, e.getMessage());
            return new BankLookupResponse(
                    false,
                    null,
                    bankCode,
                    accountNumber,
                    "Lỗi kết nối tới dịch vụ tra cứu tài khoản. Bạn vẫn có thể tự nhập tay."
            );
        }
    }

    private String extractAccountName(JsonNode root) {
        if (root == null) return null;
        String[] keys = {"accountName", "account_name", "ownerName", "owner_name", "name"};
        for (String k : keys) {
            JsonNode n = root.get(k);
            if (n != null && n.isTextual() && !n.asText().isBlank()) return n.asText();
        }
        JsonNode data = root.get("data");
        if (data != null && data.isObject()) {
            for (String k : keys) {
                JsonNode n = data.get(k);
                if (n != null && n.isTextual() && !n.asText().isBlank()) return n.asText();
            }
        }
        return null;
    }

    private String extractErrorMessage(String responseBody) {
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            for (String k : new String[]{"message", "error", "desc"}) {
                JsonNode n = root.get(k);
                if (n != null && n.isTextual() && !n.asText().isBlank()) {
                    return n.asText();
                }
            }
        } catch (Exception ignored) {
            // ignore non-JSON errors
        }
        return null;
    }
}
