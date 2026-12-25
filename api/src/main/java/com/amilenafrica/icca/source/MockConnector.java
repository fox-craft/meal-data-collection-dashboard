package com.amilenafrica.icca.source;

import com.amilenafrica.icca.config.AppProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Offline demo source. Serves the bundled ICCA XLSForms (mock/kobo-assets.json) and generates synthetic
 * submissions from Jan 2025 to today, so dashboards and the map can be demonstrated and tested without a survey
 * server. Locations are random points around approximate conservancy positions, not real data.
 */
@Component
public class MockConnector implements SourceConnector {

    private static final DateTimeFormatter KOBO_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final Pattern REF = Pattern.compile("\\$\\{([A-Za-z0-9_]+)}");

    /** Approximate positions for synthetic data only. */
    private static final Map<String, double[]> CENTROIDS = Map.ofEntries(
            Map.entry("con01", new double[]{1.05, 38.45}), Map.entry("con02", new double[]{1.25, 38.70}),
            Map.entry("con03", new double[]{0.53, 38.52}), Map.entry("con04", new double[]{0.33, 38.20}),
            Map.entry("con05", new double[]{0.55, 37.55}), Map.entry("con06", new double[]{0.75, 37.65}),
            Map.entry("con07", new double[]{0.62, 37.78}), Map.entry("con08", new double[]{0.45, 37.95}),
            Map.entry("con09", new double[]{0.85, 37.42}), Map.entry("con10", new double[]{0.68, 37.22}),
            Map.entry("con11", new double[]{0.60, 37.12}), Map.entry("con12", new double[]{0.92, 39.05}));

    private final ObjectMapper mapper;
    private final int perSurvey;
    private final List<JsonNode> assets = new ArrayList<>();
    private final Map<String, List<ObjectNode>> data = new HashMap<>();

    public MockConnector(ObjectMapper mapper, AppProperties app) throws IOException {
        this.mapper = mapper;
        this.perSurvey = app.sync() != null && app.sync().mockSubmissions() > 0 ? app.sync().mockSubmissions() : 250;
        try (InputStream in = new ClassPathResource("mock/kobo-assets.json").getInputStream()) {
            mapper.readTree(in).forEach(assets::add);
        }
    }

    @Override
    public String type() { return "MOCK"; }

    @Override
    public List<SourceForm> listForms(SourceConfig source) {
        List<SourceForm> out = new ArrayList<>();
        for (JsonNode a : assets) {
            out.add(new SourceForm(a.path("uid").asString(), a.path("name").asString(), true, submissions(a).size(),
                    "2026-12-23T10:00:00Z", Map.of()));
        }
        return out;
    }

    private JsonNode asset(String uid) {
        return assets.stream().filter(a -> a.path("uid").asString().equals(uid)).findFirst()
                .orElseThrow(() -> new SourceException("Unknown form " + uid));
    }

    @Override
    public FormSchema schema(SourceConfig source, SourceForm form) {
        return KoboConnector.toSchema(asset(form.externalId()));
    }

    @Override
    public void fetchSubmissions(SourceConfig source, SourceForm form, Instant since, Consumer<CanonicalSubmission> sink) {
        for (ObjectNode s : submissions(asset(form.externalId()))) {
            Instant t = LocalDateTime.parse(s.get("_submission_time").asString()).toInstant(ZoneOffset.UTC);
            if (since == null || !t.isBefore(since)) sink.accept(KoboConnector.toSubmission(mapper, s));
        }
    }

    // ------------------------------------------------------------------ generation

    private synchronized List<ObjectNode> submissions(JsonNode asset) {
        return data.computeIfAbsent(asset.path("uid").asString(), uid -> generate(asset));
    }

    private List<ObjectNode> generate(JsonNode asset) {
        String uid = asset.path("uid").asString();
        Random rnd = new Random(uid.hashCode());
        JsonNode content = asset.path("content");
        Map<String, List<String>> choices = new HashMap<>();
        content.path("choices").forEach(c -> choices.computeIfAbsent(c.path("list_name").asString(), k -> new ArrayList<>()).add(c.path("name").asString()));

        String formId = content.path("settings").path("form_id").asString();
        int n = switch (formId) {                       // annual returns are small, routine forms larger
            case "icca_sed_annual" -> 24;
            case "icca_governance_scorecard" -> 24;
            case "icca_perception_survey" -> 140;
            case "icca_household_survey" -> 360;
            default -> perSurvey + rnd.nextInt(perSurvey / 2 + 1);
        };
        LocalDate start = LocalDate.of(2025, 1, 1);
        long days = Duration.between(start.atStartOfDay(), LocalDate.now().atStartOfDay()).toDays();
        boolean hasGeo = false;
        for (JsonNode r : content.path("survey")) {
            String t = r.path("type").asString();
            if (t.equals("geopoint") || t.equals("geoshape")) hasGeo = true;
        }
        List<String> cons = new ArrayList<>(CENTROIDS.keySet());
        Collections.sort(cons);

        List<ObjectNode> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            // volume grows over time (sqrt skews dates towards recent months)
            LocalDate date = start.plusDays((long) (Math.sqrt(rnd.nextDouble()) * days));
            String conservancy = cons.get(Math.min(cons.size() - 1, (int) Math.abs(rnd.nextGaussian() * 4.5)));
            double[] c = CENTROIDS.get(conservancy);
            double lat = c[0] + rnd.nextGaussian() * 0.06, lon = c[1] + rnd.nextGaussian() * 0.06;

            ObjectNode s = mapper.createObjectNode();
            Map<String, String> values = new HashMap<>();
            fill(content.path("survey"), 0, content.path("survey").size(), s, values, choices, rnd, date, conservancy, lat, lon);
            LocalDateTime submitted = date.atTime(8 + rnd.nextInt(10), rnd.nextInt(60)).plusDays(rnd.nextInt(3));
            if (submitted.isAfter(LocalDateTime.now(ZoneOffset.UTC))) submitted = LocalDateTime.now(ZoneOffset.UTC).minusMinutes(5);
            s.put("_id", 100000 + i);
            s.put("_uuid", UUID.nameUUIDFromBytes((uid + i).getBytes()).toString());
            s.put("_submission_time", KOBO_TIME.format(submitted));
            s.put("_submitted_by", "enumerator" + (1 + rnd.nextInt(8)));
            ArrayNode geo = s.putArray("_geolocation");
            if (hasGeo) { geo.add(round(lat)); geo.add(round(lon)); }
            else { geo.addNull(); geo.addNull(); }
            out.add(s);
        }
        out.sort(Comparator.comparing((ObjectNode o) -> o.get("_submission_time").asString()));
        return out;
    }

    /** Fills rows [from, to) of content.survey into target; returns nothing, recursing into repeats. */
    private void fill(JsonNode rows, int from, int to, ObjectNode target, Map<String, String> values,
                      Map<String, List<String>> choices, Random rnd, LocalDate date, String conservancy, double lat, double lon) {
        for (int i = from; i < to; i++) {
            JsonNode r = rows.get(i);
            String type = r.path("type").asString();
            String name = r.path("name").asString();
            String xpath = r.path("$xpath").asString(name);
            if (type.equals("begin_repeat")) {
                int end = matchingEnd(rows, i);
                ArrayNode arr = target.putArray(xpath);
                int count = 1 + rnd.nextInt(3);
                for (int k = 0; k < count; k++) {
                    ObjectNode item = mapper.createObjectNode();
                    fill(rows, i + 1, end, item, new HashMap<>(values), choices, rnd, date, conservancy, lat, lon);
                    arr.add(item);
                }
                values.put(name + "__count", String.valueOf(count));
                i = end;
                continue;
            }
            String v = value(r, type, name, values, choices, rnd, date, conservancy, lat, lon);
            if (v != null) { target.put(xpath, v); values.put(name, v); }
        }
    }

    private static int matchingEnd(JsonNode rows, int begin) {
        int depth = 0;
        for (int i = begin; i < rows.size(); i++) {
            String t = rows.get(i).path("type").asString();
            if (t.equals("begin_repeat")) depth++;
            if (t.equals("end_repeat") && --depth == 0) return i;
        }
        return rows.size() - 1;
    }

    private String value(JsonNode r, String type, String name, Map<String, String> values, Map<String, List<String>> choices,
                         Random rnd, LocalDate date, String conservancy, double lat, double lon) {
        List<String> list = choices.getOrDefault(r.path("select_from_list_name").asString(), List.of());
        switch (type) {
            case "begin_group", "end_group", "end_repeat", "note", "start", "end", "deviceid", "username", "image", "file":
                return null;
            case "today": return date.toString();
            case "select_one": {
                if (name.equals("conservancy")) return conservancy;
                if (name.equals("consent")) return rnd.nextDouble() < 0.95 ? "yes" : "no";
                if (name.equals("year") || name.endsWith("_year")) return String.valueOf(date.getYear());
                return list.isEmpty() ? null : list.get(Math.min(list.size() - 1, (int) Math.abs(rnd.nextGaussian() * list.size() / 2.5)));
            }
            case "select_multiple": {
                if (list.isEmpty()) return null;
                Set<String> pick = new TreeSet<>();
                int k = 1 + rnd.nextInt(Math.min(2, list.size()));
                while (pick.size() < k) pick.add(list.get(rnd.nextInt(list.size())));
                return String.join(" ", pick);
            }
            case "integer": return String.valueOf(name.startsWith("p_") || name.startsWith("w_") ? rnd.nextInt(14) : rnd.nextInt(25));
            case "decimal": {
                double d = name.contains("cost") ? 5_000 + rnd.nextInt(195_000)
                        : name.startsWith("rev_") || name.startsWith("proc_") || name.startsWith("edu_") || name.startsWith("health_")
                          || name.startsWith("water_") || name.startsWith("ent_") || name.startsWith("tax_") || name.contains("invest")
                          || name.startsWith("wages") ? 50_000 + rnd.nextInt(4_000_000) : rnd.nextDouble() * 40;
                return String.valueOf(Math.round(d * 100) / 100.0);
            }
            case "date": return date.toString();
            case "dateTime": return date.atTime(6 + rnd.nextInt(12), rnd.nextInt(60)) + ":00.000+03:00";
            case "geopoint": return round(lat) + " " + round(lon) + " 1200 " + (3 + rnd.nextInt(8));
            case "geoshape": {
                double d = 0.002 + rnd.nextDouble() * 0.01;
                return String.format(Locale.ROOT, "%.6f %.6f 0 0;%.6f %.6f 0 0;%.6f %.6f 0 0;%.6f %.6f 0 0;%.6f %.6f 0 0",
                        lat, lon, lat + d, lon, lat + d, lon + d, lat, lon + d, lat, lon);
            }
            case "text": return name.contains("name") || name.contains("title") ? "Sample " + name.replace('_', ' ') : null;
            case "calculate": return calculate(r.path("calculation").asString(), name, values, rnd, date);
            default: return null;
        }
    }

    /** Evaluates simple sums of ${field} references; known ICCA calculations get plausible values. */
    private static String calculate(String expr, String name, Map<String, String> values, Random rnd, LocalDate date) {
        switch (name) {
            case "rep_year": return String.valueOf(date.getYear());
            case "rep_month": return String.valueOf(date.getMonthValue());
            case "rep_quarter": return "Q" + ((date.getMonthValue() - 1) / 3 + 1);
            case "rep_period": return date.getYear() + "-Q" + ((date.getMonthValue() - 1) / 3 + 1);
            case "n_total": return String.valueOf(parse(values.get("n_adult")) + parse(values.get("n_young")));
            case "area_ha": return String.valueOf(Math.round((0.5 + rnd.nextDouble() * 20) * 100) / 100.0);
            case "score_pct": { int sc = 40 + rnd.nextInt(60); values.put("_score", String.valueOf(sc)); return String.valueOf(sc); }
            case "meets_minimum": return parse(values.get("_score")) >= 70 ? "yes" : "no";
            case "has_benefit": return rnd.nextDouble() < 0.62 ? "1" : "0";
            case "tlu": return String.valueOf(Math.round(rnd.nextDouble() * 4000) / 100.0);
            case "sensitive": return rnd.nextDouble() < 0.2 ? "yes" : "no";
            case "n_victims": return values.getOrDefault("victims__count", "0");
            case "establishment_pct": return String.valueOf(30 + rnd.nextInt(70));
            case "pct_women_board": return String.valueOf(10 + rnd.nextInt(35));
            default: break;
        }
        if (name.startsWith("pct_")) return String.valueOf(rnd.nextInt(60));
        String stripped = REF.matcher(expr).replaceAll("").replaceAll("[\\s+]", "");
        if (!expr.contains("${") || !stripped.isEmpty()) return null;
        double sum = 0;
        Matcher m = REF.matcher(expr);
        while (m.find()) sum += parse(values.get(m.group(1)));
        return String.valueOf(Math.round(sum * 100) / 100.0);
    }

    private static double parse(String s) {
        try { return s == null ? 0 : Double.parseDouble(s); } catch (NumberFormatException e) { return 0; }
    }

    private static double round(double d) { return Math.round(d * 1e6) / 1e6; }
}
