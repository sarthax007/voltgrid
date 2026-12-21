package com.ev.charging.services.session.service;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Automatically creates daily PostgreSQL range partitions for {@code session_schema.meter_readings}
 * before readings arrive so each day's telemetry lands in its own partition.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DailyPartitionService {

    private static final DateTimeFormatter TABLE_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy_MM_dd");
    private static final DateTimeFormatter SQL_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final JdbcTemplate jdbcTemplate;
    private final Set<LocalDate> ensuredDates = ConcurrentHashMap.newKeySet();

    @PostConstruct
    public void ensureUpcomingPartitions() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        ensurePartitionForDate(today);
        ensurePartitionForDate(today.plusDays(1));
        ensurePartitionForDate(today.plusDays(2));
    }

    @Scheduled(cron = "0 5 0 * * *", zone = "UTC")
    public void rollTomorrowPartition() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        ensurePartitionForDate(today.plusDays(1));
        ensurePartitionForDate(today.plusDays(2));
    }

    public String ensurePartitionForDate(LocalDate date) {
        String partitionName = "meter_readings_" + TABLE_DATE_FORMAT.format(date);
        if (ensuredDates.contains(date)) {
            return partitionName;
        }
        String qualifiedTable = "session_schema." + partitionName;
        String fromBound = SQL_DATE_FORMAT.format(date) + " 00:00:00";
        String toBound = SQL_DATE_FORMAT.format(date.plusDays(1)) + " 00:00:00";
        String ddl = "CREATE TABLE IF NOT EXISTS " + qualifiedTable
                + " PARTITION OF session_schema.meter_readings"
                + " FOR VALUES FROM ('" + fromBound + "') TO ('" + toBound + "')";
        synchronized (this) {
            if (!ensuredDates.contains(date)) {
                Boolean exists = jdbcTemplate.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM pg_class c "
                                + "JOIN pg_namespace n ON n.oid = c.relnamespace "
                                + "WHERE n.nspname = 'session_schema' AND c.relname = ?)",
                        Boolean.class,
                        partitionName);
                if (!Boolean.TRUE.equals(exists)) {
                    jdbcTemplate.execute(ddl);
                    log.info("Created daily meter_readings partition {}", qualifiedTable);
                }
                ensuredDates.add(date);
            }
        }
        return partitionName;
    }
}
