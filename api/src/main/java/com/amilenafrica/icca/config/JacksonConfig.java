package com.amilenafrica.icca.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.StdSerializer;

@Configuration
public class JacksonConfig {

    /**
     * SQL DATE columns reach the API as java.sql.Date (queryForList). They are calendar dates and must be written as
     * yyyy-MM-dd: Jackson 3 would otherwise write an instant, which shifts the date back a day east of Greenwich.
     */
    @Bean
    JsonMapperBuilderCustomizer sqlDateAsIsoDate() {
        return builder -> builder.addModule(new SimpleModule().addSerializer(java.sql.Date.class, new SqlDateSerializer()));
    }

    static final class SqlDateSerializer extends StdSerializer<java.sql.Date> {
        SqlDateSerializer() { super(java.sql.Date.class); }

        @Override
        public void serialize(java.sql.Date value, JsonGenerator gen, SerializationContext ctx) {
            gen.writeString(value.toLocalDate().toString());
        }
    }
}
