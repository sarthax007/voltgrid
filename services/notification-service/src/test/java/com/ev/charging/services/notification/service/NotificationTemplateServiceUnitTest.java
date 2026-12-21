package com.ev.charging.services.notification.service;

import com.ev.charging.services.notification.model.Notification.Channel;
import com.ev.charging.services.notification.service.NotificationTemplateService.RenderedNotification;
import com.ev.charging.shared.kafka.KafkaConsumerSupport.InvalidEventEnvelopeException;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.events.BillingInvoiceEvent;
import com.ev.charging.shared.kafka.events.PaymentLifecycleEvent;
import com.ev.charging.shared.kafka.events.ReservationLifecycleEvent;
import com.ev.charging.shared.kafka.events.SessionLifecycleEvent;
import com.ev.charging.shared.kafka.events.SettlementPayoutCompletedEvent;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationTemplateServiceUnitTest {

    private NotificationTemplateService templateService;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        templateService = new NotificationTemplateService(mapper);
    }

    @Test
    void rendersAllSupportedDomainEventsWithExpectedChannelsAndBodies() {
        RenderedNotification confirmed = templateService.render(
                KafkaTopics.RESERVATION_CONFIRMED,
                EventEnvelope.of(KafkaTopics.RESERVATION_CONFIRMED, "tr-1", "reservation-service",
                        new ReservationLifecycleEvent(11L, 2L, 3L, "driver-1", "CONFIRMED",
                                new BigDecimal("250.00"), BigDecimal.ZERO, null)));
        assertThat(confirmed.templateCode()).isEqualTo("RESERVATION_CONFIRMED");
        assertThat(confirmed.subject()).contains("#11 Confirmed");
        assertThat(confirmed.body()).contains("INR 250.00");
        assertThat(confirmed.channels()).containsExactlyInAnyOrder(
                Channel.EMAIL, Channel.SMS, Channel.PUSH, Channel.IN_APP);

        RenderedNotification cancelled = templateService.render(
                KafkaTopics.RESERVATION_CANCELLED,
                EventEnvelope.of(KafkaTopics.RESERVATION_CANCELLED, "tr-2", "reservation-service",
                        new ReservationLifecycleEvent(12L, 2L, 3L, "driver-1", "CANCELLED",
                                new BigDecimal("250.00"), new BigDecimal("250.00"), "Driver cancelled")));
        assertThat(cancelled.templateCode()).isEqualTo("RESERVATION_CANCELLED");
        assertThat(cancelled.body()).contains("INR 250.00").contains("Driver cancelled");

        RenderedNotification started = templateService.render(
                KafkaTopics.SESSION_STARTED,
                EventEnvelope.of(KafkaTopics.SESSION_STARTED, "tr-3", "session-service",
                        new SessionLifecycleEvent(31L, 11L, 3L, "driver-1", "ACTIVE", 0.0)));
        assertThat(started.channels()).containsExactlyInAnyOrder(Channel.PUSH, Channel.IN_APP);

        RenderedNotification completed = templateService.render(
                KafkaTopics.SESSION_COMPLETED,
                EventEnvelope.of(KafkaTopics.SESSION_COMPLETED, "tr-4", "session-service",
                        new SessionLifecycleEvent(31L, 11L, 3L, "driver-1", "COMPLETED", 18.75)));
        assertThat(completed.body()).contains("18.750 kWh");

        RenderedNotification invoice = templateService.render(
                KafkaTopics.BILLING_INVOICE_GENERATED,
                EventEnvelope.of(KafkaTopics.BILLING_INVOICE_GENERATED, "tr-5", "billing-service",
                        new BillingInvoiceEvent(51L, 31L, "driver-1", 442.50, "INR")));
        assertThat(invoice.subject()).contains("Receipt & Invoice #51");
        assertThat(invoice.body()).contains("INR 442.50");

        RenderedNotification failed = templateService.render(
                KafkaTopics.PAYMENT_FAILED,
                EventEnvelope.of(KafkaTopics.PAYMENT_FAILED, "tr-6", "payment-service",
                        new PaymentLifecycleEvent(61L, 11L, "driver-1", "FAILED", 250.00, "INR", "gw-1")));
        assertThat(failed.subject()).contains("Payment #61 Failed");

        RenderedNotification payout = templateService.render(
                KafkaTopics.SETTLEMENT_PAYOUT_COMPLETED,
                EventEnvelope.of(KafkaTopics.SETTLEMENT_PAYOUT_COMPLETED, "tr-7", "settlement-service",
                        new SettlementPayoutCompletedEvent(71L, 9L, 3500.00, "INR", "PAID",
                                "PAYOUT-9", List.of(31L, 32L), Instant.now())));
        assertThat(payout.operatorId()).isEqualTo(9L);
        assertThat(payout.body()).contains("INR 3500.00").contains("2 sessions");
    }

    @Test
    void rejectsMissingRequiredFieldsForDlqRouting() {
        EventEnvelope invalid = EventEnvelope.of(
                KafkaTopics.RESERVATION_CONFIRMED, "tr-bad", "reservation-service",
                new ReservationLifecycleEvent(11L, 2L, 3L, "", "CONFIRMED",
                        BigDecimal.TEN, BigDecimal.ZERO, null));
        assertThatThrownBy(() -> templateService.render(KafkaTopics.RESERVATION_CONFIRMED, invalid))
                .isInstanceOf(InvalidEventEnvelopeException.class);
    }
}
