package com.fiscora.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiscora.exception.PaymentGatewayException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

@Slf4j
@Component
public class RazorpayClient {

    private static final String ORDERS_URL = "https://api.razorpay.com/v1/orders";
    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final String keyId;
    private final String keySecret;
    private final String webhookSecret;
    private final RestTemplate restTemplate;

    public RazorpayClient(@Value("${razorpay.key-id}") String keyId,
                          @Value("${razorpay.key-secret}") String keySecret,
                          @Value("${razorpay.webhook-secret:}") String webhookSecret) {
        this.keyId = keyId;
        this.keySecret = keySecret;
        this.webhookSecret = webhookSecret;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(10_000);
        this.restTemplate = new RestTemplate(factory);
    }

    public String getKeyId() {
        return keyId;
    }

    // Creates an order at Razorpay and returns its id (order_xxxxx). Amount is in paise.
    public String createOrder(long amountPaise, String receipt) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBasicAuth(keyId, keySecret);
        headers.setContentType(MediaType.APPLICATION_JSON);

        // Built by hand so this does not depend on which JSON library Spring is configured with.
        // The receipt only ever contains letters, digits and underscores.
        String body = "{\"amount\":" + amountPaise + ",\"currency\":\"INR\",\"receipt\":\"" + receipt + "\"}";

        String orderId = null;
        try {
            ResponseEntity<String> response = restTemplate.exchange(
                    ORDERS_URL, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
            if (response.getBody() != null) {
                orderId = JSON.readTree(response.getBody()).path("id").asText(null);
            }
        } catch (RestClientException | JsonProcessingException e) {
            log.error("Razorpay order creation failed: {}", e.getMessage());
            throw new PaymentGatewayException("Could not reach the payment gateway. Try again in a moment.");
        }

        if (orderId == null || orderId.isBlank()) {
            log.error("Razorpay order creation returned no order id");
            throw new PaymentGatewayException("The payment gateway did not return an order. Try again in a moment.");
        }
        return orderId;
    }

    // Checkout signature = HMAC_SHA256(order_id + "|" + payment_id, key_secret), hex.
    public boolean isValidPaymentSignature(String orderId, String paymentId, String signature) {
        return matches(hmacHex(keySecret, orderId + "|" + paymentId), signature);
    }

    // Webhook signature = HMAC_SHA256(raw request body, webhook secret), hex.
    public boolean isValidWebhookSignature(String rawBody, String signature) {
        if (webhookSecret == null || webhookSecret.isBlank()) {
            return false;
        }
        return matches(hmacHex(webhookSecret, rawBody), signature);
    }

    private static String hmacHex(String secret, String data) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }

    // Constant-time comparison so timing cannot reveal how much of a signature was right.
    private static boolean matches(String expected, String actual) {
        return actual != null
                && MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }
}