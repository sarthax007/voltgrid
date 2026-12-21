package com.ev.charging.shared.kafka;

import java.util.List;

/**
 * Canonical Kafka topic names, partition counts, and Dead-Letter Topic (DLQ) conventions.
 */
public final class KafkaTopics {

    public static final String STATION_UPDATED = "station.updated";
    public static final String CHARGER_STATUS_UPDATED = "charger.status.updated";
    public static final String METER_VALUES = "meter.values";

    public static final String RESERVATION_CREATED = "reservation.created";
    public static final String RESERVATION_CONFIRMED = "reservation.confirmed";
    public static final String RESERVATION_STARTED = "reservation.started";
    public static final String RESERVATION_COMPLETED = "reservation.completed";
    public static final String RESERVATION_CANCELLED = "reservation.cancelled";
    public static final String RESERVATION_EXPIRED = "reservation.expired";
    public static final String RESERVATION_NO_SHOW = "reservation.no_show";

    public static final String SESSION_STARTED = "session.started";
    public static final String SESSION_COMPLETED = "session.completed";

    public static final String PAYMENT_AUTHORIZED = "payment.authorized";
    public static final String PAYMENT_CAPTURED = "payment.captured";
    public static final String PAYMENT_REFUNDED = "payment.refunded";
    public static final String PAYMENT_FAILED = "payment.failed";

    public static final String BILLING_INVOICE_GENERATED = "billing.invoice.generated";
    public static final String BILLING_SETTLED = "billing.settled";
    public static final String LEDGER_ENTRY_POSTED = "ledger.entry.posted";
    public static final String SETTLEMENT_READY = "settlement.ready";
    public static final String SETTLEMENT_PAYOUT_COMPLETED = "settlement.payout.completed";
    public static final String OPERATOR_COMMAND_FAILED = "operator.command.failed";

    public static final String DLQ_SUFFIX = ".dlq";

    private static final List<TopicSpec> CATALOG = List.of(
            new TopicSpec(STATION_UPDATED, 6, 1, "stationId", false),
            new TopicSpec(CHARGER_STATUS_UPDATED, 12, 1, "chargerId", true),
            new TopicSpec(METER_VALUES, 12, 1, "sessionId", false),
            new TopicSpec(RESERVATION_CREATED, 6, 1, "reservationId", false),
            new TopicSpec(RESERVATION_CONFIRMED, 6, 1, "reservationId", false),
            new TopicSpec(RESERVATION_STARTED, 6, 1, "reservationId", false),
            new TopicSpec(RESERVATION_COMPLETED, 6, 1, "reservationId", false),
            new TopicSpec(RESERVATION_CANCELLED, 6, 1, "reservationId", false),
            new TopicSpec(RESERVATION_EXPIRED, 6, 1, "reservationId", false),
            new TopicSpec(RESERVATION_NO_SHOW, 6, 1, "reservationId", false),
            new TopicSpec(SESSION_STARTED, 6, 1, "sessionId", false),
            new TopicSpec(SESSION_COMPLETED, 6, 1, "sessionId", false),
            new TopicSpec(PAYMENT_AUTHORIZED, 6, 1, "paymentId", false),
            new TopicSpec(PAYMENT_CAPTURED, 6, 1, "paymentId", false),
            new TopicSpec(PAYMENT_REFUNDED, 6, 1, "paymentId", false),
            new TopicSpec(PAYMENT_FAILED, 6, 1, "paymentId", false),
            new TopicSpec(BILLING_INVOICE_GENERATED, 6, 1, "sessionId", false),
            new TopicSpec(BILLING_SETTLED, 6, 1, "sessionId", false),
            new TopicSpec(LEDGER_ENTRY_POSTED, 6, 1, "txnId", false),
            new TopicSpec(SETTLEMENT_READY, 6, 1, "operatorId", false),
            new TopicSpec(SETTLEMENT_PAYOUT_COMPLETED, 6, 1, "operatorId", false),
            new TopicSpec(OPERATOR_COMMAND_FAILED, 6, 1, "operatorCode", false));

    private KafkaTopics() {
    }

    public static String dlqTopic(String sourceTopic) {
        return sourceTopic + DLQ_SUFFIX;
    }

    public static List<TopicSpec> allTopicsWithDlq() {
        return CATALOG.stream()
                .flatMap(spec -> java.util.stream.Stream.of(
                        spec,
                        new TopicSpec(dlqTopic(spec.name()), spec.partitions(), spec.replicationFactor(),
                                spec.partitionKey(), false)))
                .toList();
    }

    public static List<TopicSpec> catalog() {
        return CATALOG;
    }

    public record TopicSpec(
            String name,
            int partitions,
            int replicationFactor,
            String partitionKey,
            boolean compacted) {
    }
}
