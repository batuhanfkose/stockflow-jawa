package com.stockflow.panel;

import java.time.Instant;
import java.util.List;

public final class PanelDtos {

    private PanelDtos() {
    }

    public record PageResponse<T>(List<T> items, int page, int size, long totalElements, long totalPages) {
    }

    public record StockRowResponse(long productId, String sku, String name, int onHand, int reserved, int available) {
    }

    public record AuditEventResponse(long id, String eventType, String actor, String resourceType,
                                     String resourceId, Instant occurredAt) {
    }

    public record MeResponse(String username, List<String> roles) {
    }
}
