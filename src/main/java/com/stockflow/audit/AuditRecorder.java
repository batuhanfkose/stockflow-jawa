package com.stockflow.audit;

import java.sql.Timestamp;
import java.time.Instant;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Append-only writer for {@code audit_events}. It only inserts, and it must run inside the caller's
 * transaction ({@link Propagation#MANDATORY}), so an audit row commits or rolls back with the change it
 * describes. Only the authenticated actor's name, the event, the resource and the timestamp are stored.
 */
@Component
public class AuditRecorder {

    private static final String INSERT =
            "INSERT INTO audit_events (event_type, actor, resource_type, resource_id, occurred_at) "
                    + "VALUES (?, ?, ?, ?, ?)";

    private static final String INSERT_STOCK_CHANGE =
            "INSERT INTO audit_events (event_type, actor, resource_type, resource_id, occurred_at, "
                    + "old_quantity, new_quantity) VALUES (?, ?, ?, ?, ?, ?, ?)";

    private final JdbcTemplate jdbc;

    public AuditRecorder(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AuditEventType type, AuditResourceType resourceType, String resourceId) {
        jdbc.update(INSERT,
                type.name(),
                currentActor(),
                resourceType.name(),
                resourceId,
                Timestamp.from(Instant.now()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordStockChange(String resourceId, int oldQuantity, int newQuantity) {
        jdbc.update(INSERT_STOCK_CHANGE,
                AuditEventType.STOCK_CHANGED.name(),
                currentActor(),
                AuditResourceType.STOCK.name(),
                resourceId,
                Timestamp.from(Instant.now()),
                oldQuantity,
                newQuantity);
    }

    // Fail closed: an event without a real authenticated actor is not recorded, and the change rolls back.
    private static String currentActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken
                || authentication.getName() == null
                || authentication.getName().isBlank()) {
            throw new IllegalStateException("audit event requires an authenticated actor");
        }
        return authentication.getName();
    }
}
