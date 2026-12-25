package com.amilenafrica.icca.sync;

import com.amilenafrica.icca.config.AppProperties;
import com.amilenafrica.icca.security.Secrets;
import com.amilenafrica.icca.source.SourceConfig;
import com.amilenafrica.icca.source.SourceConnector;
import com.amilenafrica.icca.source.SourceException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Configured survey platform connections and the connectors that serve them. */
@Component
public class SourceRegistry {

    public record Source(long id, long entityId, String type, String name, String baseUrl, String settings,
                         String secret, boolean useEnvSecret) {}

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Secrets secrets;
    private final AppProperties app;
    private final Map<String, SourceConnector> connectors;

    public SourceRegistry(NamedParameterJdbcTemplate jdbc, ObjectMapper json, Secrets secrets, AppProperties app,
                          List<SourceConnector> connectors) {
        this.jdbc = jdbc;
        this.json = json;
        this.secrets = secrets;
        this.app = app;
        this.connectors = connectors.stream().collect(Collectors.toMap(SourceConnector::type, Function.identity()));
    }

    public SourceConnector connector(String type) {
        SourceConnector c = connectors.get(type);
        if (c == null) throw new SourceException("No connector for platform " + type);
        return c;
    }

    /** Demo data may only be configured on deployments started in mock mode. */
    public boolean mockAllowed() {
        return app.defaultSource() != null && "MOCK".equals(app.defaultSource().normalisedType());
    }

    /** Enabled sources of active entities; {@code entityId} null = all. */
    public List<Source> enabled(Long entityId) {
        return jdbc.query("""
                SELECT d.id, d.entity_id, d.type, d.name, d.base_url, d.settings::text, d.secret, d.use_env_secret
                FROM data_source d JOIN entity e ON e.id = d.entity_id
                WHERE d.enabled AND e.active AND (CAST(:e AS bigint) IS NULL OR d.entity_id = :e) ORDER BY d.id
                """, new MapSqlParameterSource("e", entityId), (rs, i) -> new Source(rs.getLong(1), rs.getLong(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getBoolean(8)));
    }

    public SourceConfig config(Source s) {
        Map<String, String> settings = json.readValue(s.settings(), new TypeReference<>() {});
        String secret = s.useEnvSecret()
                ? (app.defaultSource() == null ? null : app.defaultSource().token())
                : secrets.decrypt(s.secret());
        return new SourceConfig(s.id(), s.entityId(), s.type(), s.baseUrl(), secret, settings);
    }
}
