package com.auramart.catalog.repository;

/** One row of the per-category count query: the repository's own shape, not the API's. */
public record CategoryCount(String category, long productCount) {
}
