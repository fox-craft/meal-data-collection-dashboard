package com.amilenafrica.icca.source;

import com.amilenafrica.icca.config.AppProperties;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;

/**
 * ArcGIS Survey123: forms are portal items, answers live in the related feature service (main layer plus a
 * related table per repeat). {@code baseUrl} is the portal, e.g. https://www.arcgis.com.
 *
 * <p>Settings: {@code username} (the secret is then the password, otherwise a token or API key), {@code owner}
 * or {@code surveyIds} to choose forms (owner defaults to username), {@code multiSelectFields} (the feature
 * service does not say which text fields are select_multiple), {@code serviceHosts} (extra hosts that may
 * receive the token).
 */
@Component
public class Survey123Connector implements SourceConnector {

    private static final int PAGE = 1000;
    private static final DateTimeFormatter SQL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);
    static final String LOCATION_FIELD = "_geometry";

    private final SourceHttp http;
    private final ObjectMapper mapper;
    private final ZoneId zone;

    public Survey123Connector(SourceHttp http, ObjectMapper mapper, AppProperties app) {
        this.http = http;
        this.mapper = mapper;
        this.zone = app.timezone() == null ? ZoneOffset.UTC : ZoneId.of(app.timezone());
    }

    @Override
    public String type() { return "SURVEY123"; }

    private String token(SourceConfig s) {
        if (s.secret() == null || s.secret().isBlank()) throw new SourceException("No password or token configured");
        String user = s.setting("username");
        if (user == null) return s.secret();
        JsonNode r = ok(http.postForm(URI.create(s.base() + "/sharing/rest/generateToken"), Map.of(
                "username", user, "password", s.secret(), "client", "referer", "referer", s.base(), "expiration", "120", "f", "json")));
        String token = Values.text(r, "token");
        if (token == null) throw new SourceException("ArcGIS sign-in returned no token");
        return token;
    }

    /** ArcGIS reports errors with HTTP 200. */
    private static JsonNode ok(JsonNode r) {
        if (r.has("error")) throw new SourceException("ArcGIS error " + Values.text(r.path("error"), "code") + ": "
                + Values.text(r.path("error"), "message"));
        return r;
    }

    private JsonNode call(SourceConfig s, String token, String url, Map<String, String> params) {
        Map<String, String> form = new LinkedHashMap<>(params);
        form.put("f", "json");
        form.put("token", token);
        URI uri = URI.create(url);
        allowed(s, uri);
        return ok(http.postForm(uri, form));
    }

    /** The token only goes to the portal, ArcGIS Online hosting, or a host the administrator listed. */
    private void allowed(SourceConfig s, URI uri) {
        String portal = URI.create(s.base()).getHost(), host = uri.getHost();
        boolean online = portal != null && portal.endsWith("arcgis.com") && host != null && host.endsWith(".arcgis.com");
        if (host == null || !(host.equalsIgnoreCase(portal) || online || s.list("serviceHosts").contains(host))) {
            throw new SourceException("Survey data is hosted on " + host + "; add it to the source's serviceHosts setting to allow it");
        }
    }

    @Override
    public List<SourceForm> listForms(SourceConfig s) {
        String token = token(s);
        Set<String> ids = s.list("surveyIds");
        String owner = Optional.ofNullable(s.setting("owner")).orElse(s.setting("username"));
        if (ids.isEmpty() && owner == null) throw new SourceException("Set the owner or surveyIds setting to choose which Survey123 forms to read");

        List<JsonNode> items = new ArrayList<>();
        if (!ids.isEmpty()) {
            for (String id : ids) items.add(call(s, token, s.base() + "/sharing/rest/content/items/" + SourceHttp.enc(id), Map.of()));
        } else {
            int start = 1;
            while (start > 0) {
                JsonNode page = call(s, token, s.base() + "/sharing/rest/search", Map.of(
                        "q", "type:\"Form\" AND owner:\"" + owner.replace("\"", "") + "\"", "num", "100", "start", String.valueOf(start)));
                if (!page.path("results").isArray()) throw new SourceException("Unexpected response from the ArcGIS portal (no results)");
                page.path("results").forEach(items::add);
                start = page.path("nextStart").asInt(-1);
            }
        }

        List<SourceForm> out = new ArrayList<>();
        for (JsonNode item : items) {
            String id = item.path("id").asString();
            JsonNode related = call(s, token, s.base() + "/sharing/rest/content/items/" + SourceHttp.enc(id) + "/relatedItems",
                    Map.of("relationshipType", "Survey2Service", "direction", "forward"));
            String url = Values.text(related.path("relatedItems").path(0), "url");
            if (url == null) throw new SourceException("Survey " + id + " has no related feature service");
            out.add(new SourceForm(id, item.path("title").asString(id), true, null, Values.text(item, "modified"),
                    Map.of("service", url.replaceAll("/+$", ""))));
        }
        return out;
    }

    private record Layer(int id, String name, JsonNode def) {}

    /** First layer = the survey; related tables = its repeats. */
    private List<Layer> layers(SourceConfig s, String token, SourceForm form) {
        String service = form.attributes().get("service");
        JsonNode root = call(s, token, service, Map.of());
        List<Layer> out = new ArrayList<>();
        for (String kind : List.of("layers", "tables")) {
            for (JsonNode l : root.path(kind)) {
                int id = l.path("id").asInt();
                out.add(new Layer(id, l.path("name").asString("layer_" + id), call(s, token, service + "/" + id, Map.of())));
            }
        }
        if (out.isEmpty()) throw new SourceException("The feature service of " + form.externalId() + " has no layers");
        return out;
    }

    private static Set<String> systemFields(JsonNode def) {
        Set<String> out = new HashSet<>(List.of("objectid", "globalid", "parentglobalid", "shape__area", "shape__length"));
        for (String k : List.of("objectIdField", "globalIdField")) add(out, Values.text(def, k));
        JsonNode edit = def.path("editFieldsInfo");
        for (String k : List.of("creationDateField", "creatorField", "editDateField", "editorField")) add(out, Values.text(edit, k));
        return out;
    }

    private static void add(Set<String> set, String v) { if (v != null) set.add(v.toLowerCase(Locale.ROOT)); }

    @Override
    public FormSchema schema(SourceConfig s, SourceForm form) {
        String token = token(s);
        Set<String> multi = s.list("multiSelectFields");
        List<FormSchema.Field> fields = new ArrayList<>();
        List<FormSchema.Choice> choices = new ArrayList<>();
        Set<String> lists = new HashSet<>();
        List<Layer> layers = layers(s, token, form);
        for (int i = 0; i < layers.size(); i++) {
            Layer layer = layers.get(i);
            String prefix = i == 0 ? "" : layer.name() + "/";          // repeat answers are addressed through the repeat
            if (i > 0) fields.add(new FormSchema.Field(layer.name(), layer.name(), "begin_repeat", layer.name(), null));
            String geometry = Values.text(layer.def(), "geometryType");
            if (i == 0 && geometry != null) {
                String type = geometry.endsWith("Polygon") ? "geoshape" : geometry.endsWith("Polyline") ? "geotrace" : "geopoint";
                fields.add(new FormSchema.Field(LOCATION_FIELD, LOCATION_FIELD, type, "Location", null));
            }
            Set<String> system = systemFields(layer.def());
            for (JsonNode f : layer.def().path("fields")) {
                String name = f.path("name").asString();
                if (system.contains(name.toLowerCase(Locale.ROOT))) continue;
                JsonNode domain = f.path("domain");
                boolean coded = "codedValue".equals(Values.text(domain, "type"));
                String list = coded ? domain.path("name").asString(name) : null;
                String type = multi.contains(name) ? "select_multiple" : coded ? "select_one" : switch (f.path("type").asString()) {
                    case "esriFieldTypeInteger", "esriFieldTypeSmallInteger", "esriFieldTypeBigInteger" -> "integer";
                    case "esriFieldTypeDouble", "esriFieldTypeSingle" -> "decimal";
                    case "esriFieldTypeDate", "esriFieldTypeDateOnly" -> "date";
                    default -> "text";
                };
                fields.add(new FormSchema.Field(name, prefix + name, type, f.path("alias").asString(name), list));
                if (coded && lists.add(list)) {
                    domain.path("codedValues").forEach(c -> choices.add(new FormSchema.Choice(list, c.path("code").asString(), c.path("name").asString())));
                }
            }
        }
        return new FormSchema(null, fields, choices);
    }

    @Override
    public void fetchSubmissions(SourceConfig s, SourceForm form, Instant since, Consumer<CanonicalSubmission> sink) {
        String token = token(s);
        Set<String> multi = s.list("multiSelectFields");
        List<Layer> layers = layers(s, token, form);
        Layer main = layers.get(0);
        JsonNode edit = main.def().path("editFieldsInfo");
        String created = Values.text(edit, "creationDateField"), creator = Values.text(edit, "creatorField");

        Map<String, Map<String, ArrayNode>> repeats = new LinkedHashMap<>();
        for (Layer child : layers.subList(1, layers.size())) {
            Map<String, ArrayNode> byParent = new HashMap<>();
            query(s, token, form, child, "1=1", feature -> {
                JsonNode a = feature.path("attributes");
                String parent = guid(attribute(a, "parentglobalid"));
                if (parent != null) byParent.computeIfAbsent(parent, k -> mapper.createArrayNode()).add(values(child, a, multi));
            });
            repeats.put(child.name(), byParent);
        }

        String where = since != null && created != null ? created + " >= TIMESTAMP '" + SQL.format(since) + "'" : "1=1";
        query(s, token, form, main, where, feature -> {
            JsonNode a = feature.path("attributes");
            String guid = guid(attribute(a, Optional.ofNullable(Values.text(main.def(), "globalIdField")).orElse("globalid")));
            String id = guid != null ? guid : attribute(a, Optional.ofNullable(Values.text(main.def(), "objectIdField")).orElse("objectid"));
            ObjectNode values = values(main, a, multi);
            repeats.forEach((name, byParent) -> {
                ArrayNode rows = guid == null ? null : byParent.get(guid);
                if (rows != null) values.set(name, rows);
            });
            String geometry = geometry(feature.path("geometry"));
            if (geometry != null) values.put(LOCATION_FIELD, geometry);
            OffsetDateTime submitted = created == null ? null : Values.epochMillis(a.get(created));
            sink.accept(new CanonicalSubmission(id, guid, submitted != null ? submitted : OffsetDateTime.now(ZoneOffset.UTC),
                    creator == null ? null : Values.text(a, creator), null, null, null, values));
        });
    }

    private void query(SourceConfig s, String token, SourceForm form, Layer layer, String where, Consumer<JsonNode> sink) {
        String url = form.attributes().get("service") + "/" + layer.id() + "/query";
        String order = Optional.ofNullable(Values.text(layer.def(), "objectIdField")).orElse("objectid");
        int offset = 0;
        while (true) {
            JsonNode page = call(s, token, url, Map.of("where", where, "outFields", "*", "outSR", "4326",
                    "orderByFields", order, "resultOffset", String.valueOf(offset), "resultRecordCount", String.valueOf(PAGE)));
            JsonNode features = page.path("features");
            if (!features.isArray()) throw new SourceException("Unexpected response from the feature service (no features)");
            features.forEach(sink);
            offset += features.size();
            if (features.isEmpty() || !page.path("exceededTransferLimit").asBoolean(false)) return;
        }
    }

    private ObjectNode values(Layer layer, JsonNode attributes, Set<String> multi) {
        Set<String> system = systemFields(layer.def());
        Set<String> dates = new HashSet<>();
        layer.def().path("fields").forEach(f -> {
            if ("esriFieldTypeDate".equals(Values.text(f, "type"))) dates.add(f.path("name").asString());
        });
        ObjectNode out = mapper.createObjectNode();
        attributes.properties().forEach(e -> {
            String name = e.getKey();
            JsonNode v = e.getValue();
            if (v.isNull() || system.contains(name.toLowerCase(Locale.ROOT))) return;
            if (dates.contains(name) && v.isNumber()) {
                out.put(name, Instant.ofEpochMilli(v.asLong()).atZone(zone).toOffsetDateTime().toString());
            } else if (multi.contains(name)) {
                out.put(name, v.asString().replace(',', ' ').trim().replaceAll("\\s+", " "));
            } else {
                out.put(name, v.asString());
            }
        });
        return out;
    }

    private static String attribute(JsonNode attributes, String name) {
        for (Map.Entry<String, JsonNode> e : attributes.properties()) {
            if (e.getKey().equalsIgnoreCase(name)) return e.getValue().isNull() ? null : e.getValue().asString();
        }
        return null;
    }

    private static String guid(String g) { return g == null ? null : g.replace("{", "").replace("}", "").toLowerCase(Locale.ROOT); }

    private static String geometry(JsonNode g) {
        if (g.path("x").isNumber() && g.path("y").isNumber()) return g.path("y").asDouble() + " " + g.path("x").asDouble() + " 0 0";
        JsonNode line = g.has("rings") ? g.path("rings").path(0) : g.path("paths").path(0);
        if (!line.isArray() || line.isEmpty()) return null;
        List<String> out = new ArrayList<>();
        line.forEach(p -> out.add(p.get(1).asDouble() + " " + p.get(0).asDouble() + " 0 0"));
        return String.join(";", out);
    }
}
