package com.auramart.catalog.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auramart.catalog.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;

/**
 * Step 4.12: GET /api/v1/categories, counted by the database and kept 60 s in this pod's memory.
 * As in the Redis cache tests, a row written straight to the database (behind the cache) proves
 * that an answer came from the cache.
 */
@SpringBootTest(properties = "spring.datasource.password=unused-by-testcontainers")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class CategoryApiIntegrationTest {

    private static final String CATEGORIES = "/api/v1/categories";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void countsActiveProductsPerCategoryAndLeavesOutDeletedOnes() throws Exception {
        String category = uniqueCategory();
        create(category);
        create(category);
        String deleted = create(category);
        mvc.perform(delete("/api/v1/products/" + deleted)).andExpect(status().isNoContent());

        mvc.perform(get(CATEGORIES))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key == '" + category + "')].productCount").value(2));
    }

    @Test
    void countsComeFromMemoryUntilAProductChangesOnThisPod() throws Exception {
        String category = uniqueCategory();
        create(category);
        mvc.perform(get(CATEGORIES)).andExpect(countOf(category, 1));   // counted, now cached

        // A row added behind the cache's back is not counted yet: the answer came from memory.
        jdbc.update("""
                INSERT INTO products (id, sku, name, description, category, price, currency, stock_quantity,
                                      active, version, created_at, updated_at)
                VALUES (?, ?, 'Behind The Cache', 'Inserted by a test', ?, 1.00, 'INR', 1, true, 0, now(), now())
                """, UUID.randomUUID(), "CAT-" + UUID.randomUUID().toString().toUpperCase(), category);
        mvc.perform(get(CATEGORIES)).andExpect(countOf(category, 1));

        // A change through the service clears this pod's copy, so the next answer is counted again.
        create(category);
        mvc.perform(get(CATEGORIES)).andExpect(countOf(category, 3));
    }

    private static ResultMatcher countOf(String category, int count) {
        return jsonPath("$[?(@.key == '" + category + "')].productCount").value(count);
    }

    private String create(String category) throws Exception {
        String body = """
                {"sku":"CAT-%s","name":"Category Test Item","description":"Used in category tests",
                 "category":"%s","brand":"AuraTest","price":99.00,"currency":"INR","stockQuantity":1}
                """.formatted(UUID.randomUUID().toString().toUpperCase(), category);
        String json = mvc.perform(post("/api/v1/products").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    private static String uniqueCategory() {
        return "cat-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
