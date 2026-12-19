package com.stockflow.product;

/** A product's stable stock-keeping identity; stock quantities are managed separately. */
public record Product(String sku, String name) {}
