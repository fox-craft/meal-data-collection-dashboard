package com.amilenafrica.icca.source;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

/**
 * ODK Central. Settings: {@code projectId} (required), {@code email} (web user; the secret is then the
 * password, otherwise the secret is used as a session token), {@code includeIds} (optional xmlFormIds).
 */
@Component
public class OdkCentralConnector implements SourceConnector {

    private static final int PAGE = 500;

    private final SourceHttp http;
    private final ObjectMapper mapper;

    public OdkCentralConnector(SourceHttp http, ObjectMapper mapper) {
        this.http = http;
        this.mapper = mapper;
    }

    @Override
    public String type() { return "ODK_CENTRAL"; }

    private Map<String, String> auth(SourceConfig s) {
        if (s.secret() == null || s.secret().isBlank()) throw new SourceException("No password or token configured");
        String token = s.secret();
        String email = s.setting("email");
        if (email != null) {
            JsonNode session = http.postJson(URI.create(s.base() + "/v1/sessions"), Map.of("email", email, "password", s.secret()));
            token = Values.text(session, "token");
            if (token == null) throw new SourceException("ODK Central sign-in returned no token");
        }
        return Map.of("Authorization", "Bearer " + token);
    }

    private static String forms(SourceConfig s) {
        String project = s.setting("projectId");
        if (project == null) throw new SourceException("The ODK Central project id is not set");
        return s.base() + "/v1/projects/" + SourceHttp.enc(project) + "/forms";
    }

    @Override
    public List<SourceForm> listForms(SourceConfig s) {
        Map<String, String> headers = new HashMap<>(auth(s));
        headers.put("X-Extended-Metadata", "true");
        JsonNode list = http.getJson(URI.create(forms(s)), headers);
        if (!list.isArray()) throw new SourceException("Unexpected response from ODK Central (no form list)");
        List<SourceForm> out = new ArrayList<>();
        for (JsonNode f : list) {
            if (Values.text(f, "publishedAt") == null) continue;
            JsonNode count = f.path("submissions");
            out.add(new SourceForm(f.path("xmlFormId").asString(), f.path("name").asString(f.path("xmlFormId").asString()),
                    "open".equals(Values.text(f, "state")), count.isNumber() ? count.asInt() : null,
                    Values.text(f, "publishedAt") + " " + Values.text(f, "hash"), Map.of()));
        }
        return out;
    }

    @Override
    public FormSchema schema(SourceConfig s, SourceForm form) {
        return XFormParser.parse(http.get(URI.create(forms(s) + "/" + SourceHttp.enc(form.externalId()) + ".xml"), auth(s)));
    }

    @Override
    public void fetchSubmissions(SourceConfig s, SourceForm form, Instant since, Consumer<CanonicalSubmission> sink) {
        Map<String, String> headers = auth(s);
        String url = forms(s) + "/" + SourceHttp.enc(form.externalId()) + ".svc/Submissions?%24expand=*&%24top=" + PAGE;
        if (since != null) url += "&%24filter=" + SourceHttp.enc("__system/submissionDate ge " + since);
        URI next = URI.create(url);
        while (next != null) {
            JsonNode page = http.getJson(next, headers);
            if (!page.path("value").isArray()) throw new SourceException("Unexpected response from ODK Central (no value list)");
            for (JsonNode row : page.path("value")) {
                if (Values.text(row.path("__system"), "deletedAt") == null) sink.accept(toSubmission(row));
            }
            String link = Values.text(page, "@odata.nextLink");
            next = link == null || page.path("value").isEmpty() ? null : SourceHttp.sameOrigin(s.base(), link);
        }
    }

    CanonicalSubmission toSubmission(JsonNode row) {
        JsonNode system = row.path("__system");
        ObjectNode values = mapper.createObjectNode();
        copy(row, values);
        String id = Values.text(row, "__id");
        String review = Values.text(system, "reviewState");
        return new CanonicalSubmission(id, id == null ? null : id.replaceFirst("^uuid:", ""),
                Values.submitted(Values.text(system, "submissionDate")), Values.text(system, "submitterName"),
                review, null, null, values);
    }

    /** Lifts group objects into their parent, turns GeoJSON into XLSForm geometry text, keeps repeats as arrays. */
    private void copy(JsonNode from, ObjectNode to) {
        from.properties().forEach(e -> {
            String key = e.getKey();
            JsonNode v = e.getValue();
            if (key.startsWith("__") || key.contains("@odata") || key.equals("meta") || v.isNull()) return;
            if (v.isObject()) {
                String geometry = geometry(v);
                if (geometry != null) to.put(key, geometry);
                else copy(v, to);
            } else if (v.isArray()) {
                ArrayNode arr = mapper.createArrayNode();
                v.forEach(item -> {
                    if (item.isObject()) {
                        ObjectNode child = mapper.createObjectNode();
                        copy(item, child);
                        arr.add(child);
                    }
                });
                to.set(key, arr);
            } else {
                to.set(key, v);
            }
        });
    }

    private static String geometry(JsonNode g) {
        String type = Values.text(g, "type");
        JsonNode c = g.get("coordinates");
        if (type == null || c == null || !c.isArray()) return null;
        String accuracy = Optional.ofNullable(Values.text(g.path("properties"), "accuracy")).orElse("0");
        return switch (type) {
            case "Point" -> point(c, accuracy);
            case "LineString" -> join(c);
            case "Polygon" -> c.isEmpty() ? null : join(c.get(0));
            default -> null;
        };
    }

    private static String join(JsonNode points) {
        List<String> out = new ArrayList<>();
        points.forEach(p -> out.add(point(p, "0")));
        return String.join(";", out);
    }

    /** GeoJSON is (lon, lat, alt); XLSForm text is "lat lon alt accuracy". */
    private static String point(JsonNode p, String accuracy) {
        if (p.size() < 2) return null;
        return p.get(1).asDouble() + " " + p.get(0).asDouble() + " " + (p.size() > 2 ? p.get(2).asDouble() : 0) + " " + accuracy;
    }
}
