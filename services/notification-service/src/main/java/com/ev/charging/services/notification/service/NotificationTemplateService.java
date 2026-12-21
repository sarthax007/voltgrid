package com.ev.charging.services.notification.service;

import com.ev.charging.services.notification.model.Notification.Channel;
import com.ev.charging.shared.kafka.KafkaConsumerSupport.InvalidEventEnvelopeException;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Renders channel messages and recipient metadata from canonical domain {@link EventEnvelope} payloads.
 */
@Service
@RequiredArgsConstructor
public class NotificationTemplateService {

    private final ObjectMapper objectMapper;

    public RenderedNotification render(String topic, EventEnvelope envelope) {
        JsonNode payload = objectMapper.valueToTree(envelope.getPayload());
        if (payload == null || payload.isNull() || payload.isMissingNode()) {
            throw new InvalidEventEnvelopeException("EventEnvelope payload missing for topic " + topic);
        }

        return switch (topic) {
            case KafkaTopics.RESERVATION_CONFIRMED -> renderReservationConfirmed(payload);
            case KafkaTopics.RESERVATION_CANCELLED -> renderReservationCancelled(payload);
            case KafkaTopics.SESSION_STARTED -> renderSessionStarted(payload);
            case KafkaTopics.SESSION_COMPLETED -> renderSessionCompleted(payload);
            case KafkaTopics.BILLING_INVOICE_GENERATED -> renderInvoiceGenerated(payload);
            case KafkaTopics.PAYMENT_FAILED -> renderPaymentFailed(payload);
            case KafkaTopics.SETTLEMENT_PAYOUT_COMPLETED -> renderSettlementPayoutCompleted(payload);
            default -> throw new InvalidEventEnvelopeException("Unsupported notification topic: " + topic);
        };
    }

    private RenderedNotification renderReservationConfirmed(JsonNode p) {
        String userId = requireText(p, "userId", KafkaTopics.RESERVATION_CONFIRMED);
        long reservationId = requireLong(p, "reservationId", KafkaTopics.RESERVATION_CONFIRMED);
        long stationId = p.path("stationId").asLong(0L);
        long chargerId = p.path("chargerId").asLong(0L);
        String deposit = formatMoney(p.path("depositAmount"), "INR");
        String subject = "Reservation #" + reservationId + " Confirmed";
        String body = "Your EV charging reservation #" + reservationId
                + " at station #" + stationId + " (charger #" + chargerId
                + ") is confirmed. Pre-authorized deposit: " + deposit + ".";
        return new RenderedNotification(
                "RESERVATION_CONFIRMED",
                subject,
                body,
                userId,
                null,
                List.of(Channel.EMAIL, Channel.SMS, Channel.PUSH, Channel.IN_APP));
    }

    private RenderedNotification renderReservationCancelled(JsonNode p) {
        String userId = requireText(p, "userId", KafkaTopics.RESERVATION_CANCELLED);
        long reservationId = requireLong(p, "reservationId", KafkaTopics.RESERVATION_CANCELLED);
        String refunded = formatMoney(p.path("refundedAmount"), "INR");
        String reason = p.path("reason").asText("Cancelled as requested");
        String subject = "Reservation #" + reservationId + " Cancelled";
        String body = "Reservation #" + reservationId + " has been cancelled ("
                + reason + "). Refund amount: " + refunded + ".";
        return new RenderedNotification(
                "RESERVATION_CANCELLED",
                subject,
                body,
                userId,
                null,
                List.of(Channel.EMAIL, Channel.SMS, Channel.PUSH, Channel.IN_APP));
    }

    private RenderedNotification renderSessionStarted(JsonNode p) {
        String userId = requireText(p, "userId", KafkaTopics.SESSION_STARTED);
        long sessionId = requireLong(p, "sessionId", KafkaTopics.SESSION_STARTED);
        long chargerId = p.path("chargerId").asLong(0L);
        String subject = "Charging Session #" + sessionId + " Started";
        String body = "Charging has started for session #" + sessionId
                + " on charger #" + chargerId + ". Live telemetry is active.";
        return new RenderedNotification(
                "SESSION_STARTED",
                subject,
                body,
                userId,
                null,
                List.of(Channel.PUSH, Channel.IN_APP));
    }

    private RenderedNotification renderSessionCompleted(JsonNode p) {
        String userId = requireText(p, "userId", KafkaTopics.SESSION_COMPLETED);
        long sessionId = requireLong(p, "sessionId", KafkaTopics.SESSION_COMPLETED);
        String energy = formatEnergy(p.path("energyKwh"));
        String subject = "Charging Session #" + sessionId + " Complete";
        String body = "Your charging session #" + sessionId + " is complete. Energy delivered: "
                + energy + " kWh. Your receipt will follow shortly.";
        return new RenderedNotification(
                "SESSION_COMPLETED",
                subject,
                body,
                userId,
                null,
                List.of(Channel.EMAIL, Channel.SMS, Channel.PUSH, Channel.IN_APP));
    }

    private RenderedNotification renderInvoiceGenerated(JsonNode p) {
        String userId = requireText(p, "userId", KafkaTopics.BILLING_INVOICE_GENERATED);
        long invoiceId = requireLong(p, "invoiceId", KafkaTopics.BILLING_INVOICE_GENERATED);
        long sessionId = p.path("sessionId").asLong(0L);
        String currency = p.path("currency").asText("INR");
        String total = formatMoney(p.path("totalAmount"), currency);
        String subject = "Charging Receipt & Invoice #" + invoiceId;
        String body = "Receipt #" + invoiceId + " for charging session #" + sessionId
                + " is ready. Total billed amount: " + total + ".";
        return new RenderedNotification(
                "BILLING_INVOICE_GENERATED",
                subject,
                body,
                userId,
                null,
                List.of(Channel.EMAIL, Channel.IN_APP));
    }

    private RenderedNotification renderPaymentFailed(JsonNode p) {
        String userId = requireText(p, "userId", KafkaTopics.PAYMENT_FAILED);
        long paymentId = requireLong(p, "paymentId", KafkaTopics.PAYMENT_FAILED);
        long reservationId = p.path("reservationId").asLong(0L);
        String currency = p.path("currency").asText("INR");
        String amount = formatMoney(p.path("amount"), currency);
        String subject = "Payment #" + paymentId + " Failed";
        String body = "Payment #" + paymentId + " of " + amount
                + " for reservation #" + reservationId + " could not be processed. Please retry.";
        return new RenderedNotification(
                "PAYMENT_FAILED",
                subject,
                body,
                userId,
                null,
                List.of(Channel.EMAIL, Channel.SMS, Channel.PUSH, Channel.IN_APP));
    }

    private RenderedNotification renderSettlementPayoutCompleted(JsonNode p) {
        long operatorId = requireLong(p, "operatorId", KafkaTopics.SETTLEMENT_PAYOUT_COMPLETED);
        long payoutId = requireLong(p, "payoutId", KafkaTopics.SETTLEMENT_PAYOUT_COMPLETED);
        String currency = p.path("currency").asText("INR");
        String amount = formatMoney(p.path("amount"), currency);
        String ledgerTxnId = p.path("ledgerTxnId").asText("N/A");
        int sessionsCount = p.path("sessionIds").isArray() ? p.path("sessionIds").size() : 0;
        String subject = "Settlement Payout #" + payoutId + " Completed";
        String body = "Payout #" + payoutId + " of " + amount + " for operator #" + operatorId
                + " (" + sessionsCount + " sessions, ledger txn " + ledgerTxnId + ") has completed.";
        return new RenderedNotification(
                "SETTLEMENT_PAYOUT_COMPLETED",
                subject,
                body,
                null,
                operatorId,
                List.of(Channel.EMAIL, Channel.IN_APP));
    }

    private static String requireText(JsonNode node, String field, String topic) {
        if (!node.hasNonNull(field) || node.get(field).asText().isBlank()) {
            throw new InvalidEventEnvelopeException(topic + " missing required field: " + field);
        }
        return node.get(field).asText().trim();
    }

    private static long requireLong(JsonNode node, String field, String topic) {
        if (!node.hasNonNull(field) || !node.get(field).isNumber()) {
            throw new InvalidEventEnvelopeException(topic + " missing numeric field: " + field);
        }
        return node.get(field).asLong();
    }

    private static String formatMoney(JsonNode node, String currency) {
        BigDecimal value = (node == null || node.isNull() || node.isMissingNode() || !node.isNumber())
                ? BigDecimal.ZERO
                : node.decimalValue();
        return currency + " " + value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String formatEnergy(JsonNode node) {
        BigDecimal value = (node == null || node.isNull() || node.isMissingNode() || !node.isNumber())
                ? BigDecimal.ZERO
                : node.decimalValue();
        return value.setScale(3, RoundingMode.HALF_UP).toPlainString();
    }

    public record RenderedNotification(
            String templateCode,
            String subject,
            String body,
            String userId,
            Long operatorId,
            List<Channel> channels) {
    }
}
