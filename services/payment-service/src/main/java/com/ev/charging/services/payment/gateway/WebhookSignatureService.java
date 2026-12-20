package com.ev.charging.services.payment.gateway;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Computes and verifies HMAC-SHA256 signatures for incoming payment gateway webhooks.
 */
@Service
@RequiredArgsConstructor
public class WebhookSignatureService {

    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final String SHA256_PREFIX = "sha256=";

    private final PaymentGatewayProperties properties;

    public String sign(String rawPayload) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            SecretKeySpec keySpec = new SecretKeySpec(
                    properties.getWebhookSecret().getBytes(StandardCharsets.UTF_8),
                    HMAC_SHA256);
            mac.init(keySpec);
            byte[] hmacBytes = mac.doFinal(rawPayload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hmacBytes);
        } catch (NoSuchAlgorithmException | InvalidKeyException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 signature", ex);
        }
    }

    public boolean isValid(String signatureHeader, String rawPayload) {
        if (signatureHeader == null || signatureHeader.isBlank() || rawPayload == null) {
            return false;
        }
        String normalized = signatureHeader.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith(SHA256_PREFIX)) {
            normalized = normalized.substring(SHA256_PREFIX.length());
        }
        String expected = sign(rawPayload);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                normalized.getBytes(StandardCharsets.UTF_8));
    }

    public void verifyOrThrow(String signatureHeader, String rawPayload) {
        if (!isValid(signatureHeader, rawPayload)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid webhook signature");
        }
    }
}
