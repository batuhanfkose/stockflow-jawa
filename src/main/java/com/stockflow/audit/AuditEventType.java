package com.stockflow.audit;

/** Successful state changes that are recorded in {@code audit_events}. */
public enum AuditEventType {
    CATEGORY_CREATED,
    WAREHOUSE_CREATED,
    PRODUCT_CREATED,
    STOCK_CHANGED,
    ORDER_CREATED,
    ORDER_CANCELLED
}
