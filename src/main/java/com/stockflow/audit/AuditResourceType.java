package com.stockflow.audit;

/** Kind of entity an audit event refers to. */
public enum AuditResourceType {
    CATEGORY,
    WAREHOUSE,
    PRODUCT,
    /** Resource ID is {@code warehouseId:productId}, the stock row's natural key. */
    STOCK,
    ORDER
}
