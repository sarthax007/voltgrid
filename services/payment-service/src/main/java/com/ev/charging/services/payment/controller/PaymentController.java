package com.ev.charging.services.payment.controller;

import com.ev.charging.services.payment.dto.CaptureRequest;
import com.ev.charging.services.payment.dto.PaymentResponse;
import com.ev.charging.services.payment.dto.PreAuthRequest;
import com.ev.charging.services.payment.dto.RefundRequest;
import com.ev.charging.services.payment.dto.WebhookAckResponse;
import com.ev.charging.services.payment.service.PaymentLifecycleService;
import com.ev.charging.services.payment.service.PaymentLifecycleService.PaymentOperationResult;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping({"/payments", "/v1/payments"})
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentLifecycleService lifecycleService;

    @PostMapping({"/preauth", "/intents"})
    public ResponseEntity<PaymentResponse> preAuthorize(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @Valid @RequestBody PreAuthRequest request) {
        PaymentOperationResult result = lifecycleService.preAuthorize(idempotencyKey, request, traceId);
        return ResponseEntity.status(result.status()).body(result.body());
    }

    @PostMapping("/{paymentId}/capture")
    public ResponseEntity<PaymentResponse> capture(
            @PathVariable Long paymentId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @Valid @RequestBody(required = false) CaptureRequest request) {
        PaymentOperationResult result = lifecycleService.capture(paymentId, idempotencyKey, request, traceId);
        return ResponseEntity.status(result.status()).body(result.body());
    }

    @PostMapping("/{paymentId}/refund")
    public ResponseEntity<PaymentResponse> refund(
            @PathVariable Long paymentId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @Valid @RequestBody(required = false) RefundRequest request) {
        PaymentOperationResult result = lifecycleService.refund(paymentId, idempotencyKey, request, traceId);
        return ResponseEntity.status(result.status()).body(result.body());
    }

    @GetMapping("/{paymentId}")
    public PaymentResponse getPayment(@PathVariable Long paymentId) {
        return lifecycleService.getPayment(paymentId);
    }

    @GetMapping
    public List<PaymentResponse> getByReservation(@RequestParam Long reservationId) {
        return lifecycleService.getPaymentsByReservation(reservationId);
    }

    @PostMapping("/webhooks/gateway")
    public WebhookAckResponse handleGatewayWebhook(
            @RequestHeader(value = "X-Signature", required = false) String signature,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @RequestBody String rawPayload) {
        return lifecycleService.processWebhook(signature, rawPayload, traceId);
    }
}
