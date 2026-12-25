package com.amilenafrica.icca.source;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;

/**
 * KoboToolbox (KPI API v2). Settings: {@code includeIds} (optional asset uids). Secret: API token.
 */
@Component
public class KoboConnector implements SourceConnector {

    private static final DateTimeFormatter KOBO_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(ZoneOffset.UTC);
    private static final int PAGE = 1000;

    private final SourceHttp http;
    private final ObjectMapper mapper;

    public KoboConnector(SourceHttp http, ObjectMapper mapper) {
        this.http = http;
        this.mapper = mapper;
    }

    @Override
    public String type() { return "KOBO"; }

    private static Map<String, String> auth(SourceConfig s) {
        if (s.secret() == null || s.secret().isBlank()) throw new SourceException("No API token configured");
        return Map.of("Authorization", "Token " + s.secret(), "Accept", "application/json");
    }

    @Override
    public List<SourceForm> listForms(SourceConfig s) {
        List<SourceForm> out = new ArrayList<>();
        URI next = URI.create(s.base() + "/api/v2/assets/?format=json&limit=200&q=" + SourceHttp.enc("asset_type:survey"));
        while (next != null) {
            JsonNode page = http.getJson(next, auth(s));
            requireResults(page);
            for (JsonNode a : page.path("results")) out.add(form(a));
            next = nextUri(s, page);
        }
        return out;
    }

    static SourceForm form(JsonNode a) {
        JsonNode count = a.path("deployment__submission_count");
        return new SourceForm(a.path("uid").asString(), a.path("name").asString("Untitled survey"),
                a.path("deployment__active").asBoolean(false), count.isNumber() ? count.asInt() : null,
                Values.text(a, "date_modified"), Map.of());
    }

    @Override
    public FormSchema schema(SourceConfig s, SourceForm form) {
        return toSchema(http.getJson(URI.create(s.base() + "/api/v2/assets/" + SourceHttp.enc(form.externalId()) + "/?format=json"), auth(s)));
    }

    static FormSchema toSchema(JsonNode asset) {
        JsonNode content = asset.path("content");
        JsonNode settings = content.path("settings");
        String formId = Optional.ofNullable(Values.text(settings, "form_id")).orElse(Values.text(settings, "id_string"));
        List<FormSchema.Field> fields = new ArrayList<>();
        for (JsonNode r : content.path("survey")) {
            String type = r.path("type").asString();
            String name = Optional.ofNullable(Values.text(r, "name")).orElse(Values.text(r, "$autoname"));
            if (name == null || type.startsWith("end_") || type.equals("begin_group")) continue;
            fields.add(new FormSchema.Field(name, r.path("$xpath").asString(name), type, label(r.get("label")),
                    Values.text(r, "select_from_list_name")));
        }
        List<FormSchema.Choice> choices = new ArrayList<>();
        for (JsonNode c : content.path("choices")) {
            String name = Optional.ofNullable(Values.text(c, "name")).orElse(Values.text(c, "$autovalue"));
            if (name != null) choices.add(new FormSchema.Choice(c.path("list_name").asString(), name, label(c.get("label"))));
        }
        return new FormSchema(formId, fields, choices);
    }

    private static String label(JsonNode l) {
        if (l == null || l.isNull()) return null;
        if (l.isArray()) {
            for (JsonNode x : l) if (!x.isNull() && !x.asString().isBlank()) return x.asString();
            return null;
        }
        return l.asString();
    }

    @Override
    public void fetchSubmissions(SourceConfig s, SourceForm form, Instant since, Consumer<CanonicalSubmission> sink) {
        StringBuilder url = new StringBuilder(s.base()).append("/api/v2/assets/").append(SourceHttp.enc(form.externalId()))
                .append("/data/?format=json&limit=").append(PAGE)
                .append("&sort=").append(SourceHttp.enc("{\"_submission_time\":1}"));
        if (since != null) {
            url.append("&query=").append(SourceHttp.enc("{\"_submission_time\":{\"$gte\":\"" + KOBO_TIME.format(since) + "\"}}"));
        }
        URI next = URI.create(url.toString());
        while (next != null) {
            JsonNode page = http.getJson(next, auth(s));
            requireResults(page);
            page.path("results").forEach(raw -> sink.accept(toSubmission(mapper, raw)));
            next = nextUri(s, page);
        }
    }

    /** An unexpected body must be an error, never "no submissions". */
    private static void requireResults(JsonNode page) {
        if (!page.path("results").isArray()) throw new SourceException("Unexpected response from KoboToolbox (no results list)");
    }

    public static CanonicalSubmission toSubmission(ObjectMapper mapper, JsonNode raw) {
        ObjectNode values = mapper.createObjectNode();
        raw.properties().forEach(e -> {
            if (!e.getKey().startsWith("_") && !e.getKey().startsWith("meta/") && !e.getKey().startsWith("formhub/")) {
                values.set(e.getKey(), e.getValue());
            }
        });
        Double lat = null, lon = null;
        JsonNode geo = raw.get("_geolocation");
        if (geo != null && geo.isArray() && geo.size() == 2 && geo.get(0).isNumber() && geo.get(1).isNumber()) {
            lat = geo.get(0).asDouble();
            lon = geo.get(1).asDouble();
        }
        JsonNode vs = raw.get("_validation_status");
        String validation = vs != null && vs.isObject() ? vs.path("label").asString(Values.text(vs, "uid")) : null;
        return new CanonicalSubmission(Values.text(raw, "_id"), Values.text(raw, "_uuid"),
                Values.submitted(Values.text(raw, "_submission_time")), Values.text(raw, "_submitted_by"),
                validation, lat, lon, values);
    }

    private static URI nextUri(SourceConfig s, JsonNode page) {
        String n = Values.text(page, "next");
        return n == null || n.isBlank() ? null : SourceHttp.sameOrigin(s.base(), n);
    }
}
