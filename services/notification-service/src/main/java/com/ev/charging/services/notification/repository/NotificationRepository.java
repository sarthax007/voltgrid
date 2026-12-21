package com.ev.charging.services.notification.repository;

import com.ev.charging.services.notification.model.Notification;
import com.ev.charging.services.notification.model.Notification.Channel;
import com.ev.charging.services.notification.model.Notification.DeliveryStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    List<Notification> findByUserIdOrderByCreatedAtDescIdDesc(String userId);

    List<Notification> findByUserIdAndChannelOrderByCreatedAtDescIdDesc(String userId, Channel channel);

    List<Notification> findByOperatorIdOrderByCreatedAtDescIdDesc(Long operatorId);

    List<Notification> findByOperatorIdAndChannelOrderByCreatedAtDescIdDesc(Long operatorId, Channel channel);

    boolean existsByEventIdAndChannel(String eventId, Channel channel);

    long countByUserIdAndStatus(String userId, DeliveryStatus status);

    @Query(value = """
            SELECT * FROM notification_schema.notifications
            WHERE status = 'FAILED'
              AND retry_count < max_retries
              AND next_attempt_at IS NOT NULL
              AND next_attempt_at <= :now
            ORDER BY next_attempt_at ASC, id ASC
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Notification> claimDueRetries(@Param("now") Instant now, @Param("limit") int limit);
}
