package com.auramart.catalog.dto;

/** One category and how many active products it has. */
public record CategoryResponse(String key, long productCount) {
}
