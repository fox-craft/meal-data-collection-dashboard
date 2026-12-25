package com.amilenafrica.icca.config;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JacksonConfigTest {

    @Test
    void writesSqlDatesAsCalendarDates() {
        JsonMapper.Builder builder = JsonMapper.builder();
        new JacksonConfig().sqlDateAsIsoDate().customize(builder);

        assertEquals("\"2025-02-01\"", builder.build().writeValueAsString(java.sql.Date.valueOf("2025-02-01")));
    }
}
