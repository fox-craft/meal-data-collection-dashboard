package com.amilenafrica.icca.source;

import com.amilenafrica.icca.config.AppProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/** The connectors against a local server answering in the shapes the platforms document. */
class ConnectorTest {

    private final ObjectMapper om = new ObjectMapper();
    private HttpServer server;
    private String base;
    private final List<String> requests = new ArrayList<>();
    private Function<String, String> handler = path -> null;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String request = URLDecoder.decode(ex.getRequestURI().toString(), StandardCharsets.UTF_8)
                    + " " + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(request);
            String body = handler.apply(request);
            byte[] out = (body == null ? "{}" : body).getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(body == null ? 404 : 200, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() { server.stop(0); }

    private AppProperties app(boolean allowPrivate) {
        return new AppProperties("Africa/Nairobi", new AppProperties.Sync(false, allowPrivate, 0), null, null, null, null, null);
    }

    private SourceHttp http(boolean allowPrivate) { return new SourceHttp(RestClient.builder(), om, app(allowPrivate)); }

    private SourceConfig config(String type, Map<String, String> settings) {
        return new SourceConfig(1, 1, type, base, "secret", settings);
    }

    private static List<CanonicalSubmission> fetch(SourceConnector c, SourceConfig s, SourceForm f, Instant since) {
        List<CanonicalSubmission> out = new ArrayList<>();
        c.fetchSubmissions(s, f, since, out::add);
        return out;
    }

    @Test
    void koboFollowsPagesOnTheConfiguredHostOnly() {
        handler = r -> r.contains("start=1") ? "{\"results\":[{\"_id\":2}],\"next\":null}"
                : "{\"results\":[{\"_id\":1,\"g/q\":\"a\"}],\"next\":\"http://attacker.invalid/api/v2/assets/x/data/?start=1\"}";
        var subs = fetch(new KoboConnector(http(true), om), config("KOBO", Map.of()),
                new SourceForm("x", "X", true, 2, "1", Map.of()), null);
        assertEquals(List.of("1", "2"), subs.stream().map(CanonicalSubmission::externalId).toList());
        assertEquals("a", subs.get(0).values().get("g/q").asString());
    }

    @Test
    void anUnexpectedBodyIsAnErrorNotAnEmptySurvey() {
        handler = r -> "{\"detail\":\"maintenance\"}";
        assertThrows(SourceException.class, () -> fetch(new KoboConnector(http(true), om), config("KOBO", Map.of()),
                new SourceForm("x", "X", true, 2, "1", Map.of()), null));
    }

    @Test
    void privateAddressesAreRefusedUnlessAllowed() {
        assertThrows(SourceException.class, () -> new KoboConnector(http(false), om).listForms(config("KOBO", Map.of())));
        assertTrue(requests.isEmpty());
    }

    private static final String XFORM = """
            <?xml version="1.0"?>
            <h:html xmlns="http://www.w3.org/2002/xforms" xmlns:h="http://www.w3.org/1999/xhtml" xmlns:jr="http://openrosa.org/javarosa">
              <h:head><h:title>HH</h:title><model>
                <itext><translation lang="en"><text id="y"><value>Yes</value></text><text id="n"><value>No</value></text></translation></itext>
                <instance><data id="hh_form"><who><resp_name/></who><consent/><gps/><child jr:template=""><age/></child><child><age/></child><meta><instanceID/></meta></data></instance>
                <instance id="yn"><root><item><itextId>y</itextId><name>yes</name></item><item><itextId>n</itextId><name>no</name></item></root></instance>
                <bind nodeset="/data/who/resp_name" type="string"/>
                <bind nodeset="/data/consent" type="string"/>
                <bind nodeset="/data/gps" type="geopoint"/>
                <bind nodeset="/data/child/age" type="int"/>
              </model></h:head>
              <h:body>
                <group ref="/data/who"><input ref="/data/who/resp_name"><label>Respondent name</label></input></group>
                <select1 ref="/data/consent"><label>Consent?</label>
                  <itemset nodeset="instance('yn')/root/item"><value ref="name"/><label ref="jr:itext(itextId)"/></itemset></select1>
                <input ref="/data/gps"><label>Home</label></input>
                <group ref="/data/child"><label>Children</label><repeat nodeset="/data/child"><input ref="/data/child/age"><label>Age</label></input></repeat></group>
              </h:body>
            </h:html>
            """;

    @Test
    void odkCentralReadsTheXFormAndNestedSubmissions() {
        handler = r -> {
            if (r.startsWith("/v1/sessions")) return "{\"token\":\"T\"}";
            if (r.startsWith("/v1/projects/3/forms/hh_form.xml")) return XFORM;
            if (r.startsWith("/v1/projects/3/forms/hh_form.svc/Submissions")) return """
                    {"value":[
                      {"__id":"uuid:abc","__system":{"submissionDate":"2026-02-03T04:05:06.000Z","submitterName":"Ann","reviewState":"approved"},
                       "who":{"resp_name":"Jane"},"consent":"yes",
                       "gps":{"type":"Point","coordinates":[37.5,0.5,1200],"properties":{"accuracy":4}},
                       "child":[{"__id":"c1","age":4}],"meta":{"instanceID":"uuid:abc"}},
                      {"__id":"uuid:gone","__system":{"deletedAt":"2026-02-04T00:00:00.000Z"}}]}
                    """;
            if (r.startsWith("/v1/projects/3/forms")) return """
                    [{"xmlFormId":"hh_form","name":"HH","state":"open","publishedAt":"2026-01-01T00:00:00Z","hash":"h","submissions":1},
                     {"xmlFormId":"draft","name":"Draft","publishedAt":null}]
                    """;
            return null;
        };
        var odk = new OdkCentralConnector(http(true), om);
        var cfg = config("ODK_CENTRAL", Map.of("projectId", "3", "email", "a@b.c"));
        var forms = odk.listForms(cfg);
        assertEquals(List.of("hh_form"), forms.stream().map(SourceForm::externalId).toList());

        FormSchema schema = odk.schema(cfg, forms.get(0));
        assertEquals("hh_form", schema.formId());
        assertEquals(List.of("resp_name:text", "consent:select_one", "gps:geopoint", "child:begin_repeat", "age:integer"),
                schema.fields().stream().map(f -> f.name() + ":" + f.type()).toList());
        assertEquals("who/resp_name", schema.fields().get(0).path());
        assertEquals(List.of("yes=Yes", "no=No"), schema.choices().stream().map(c -> c.name() + "=" + c.label()).toList());

        var subs = fetch(odk, cfg, forms.get(0), Instant.parse("2026-01-01T00:00:00Z"));
        assertEquals(1, subs.size());
        var v = subs.get(0).values();
        assertEquals("Jane", v.get("resp_name").asString());
        assertEquals("0.5 37.5 1200.0 4", v.get("gps").asString());
        assertEquals(4, v.get("child").get(0).get("age").asInt());
        assertEquals("Ann", subs.get(0).submittedBy());
        assertTrue(requests.stream().anyMatch(r -> r.contains("__system/submissionDate ge 2026-01-01T00:00:00Z")));
    }

    @Test
    void survey123ReadsTheFeatureServiceWithRepeats() {
        String service = "/rest/services/hh/FeatureServer";
        handler = r -> {
            String path = r.substring(0, r.indexOf(' '));
            if (path.equals("/sharing/rest/search")) return "{\"results\":[{\"id\":\"item1\",\"title\":\"HH\",\"modified\":5}],\"nextStart\":-1}";
            if (path.endsWith("/relatedItems")) return "{\"relatedItems\":[{\"url\":\"" + base + service + "\"}]}";
            if (path.equals(service)) return "{\"layers\":[{\"id\":0,\"name\":\"survey\"}],\"tables\":[{\"id\":1,\"name\":\"child\"}]}";
            if (path.equals(service + "/0")) return """
                    {"objectIdField":"objectid","globalIdField":"globalid","geometryType":"esriGeometryPoint",
                     "editFieldsInfo":{"creationDateField":"CreationDate","creatorField":"Creator"},
                     "fields":[{"name":"objectid","type":"esriFieldTypeOID"},{"name":"globalid","type":"esriFieldTypeGlobalID"},
                       {"name":"consent","type":"esriFieldTypeString","domain":{"type":"codedValue","name":"yn","codedValues":[{"code":"yes","name":"Yes"}]}},
                       {"name":"foods","type":"esriFieldTypeString"},{"name":"CreationDate","type":"esriFieldTypeDate"},{"name":"Creator","type":"esriFieldTypeString"}]}
                    """;
            if (path.equals(service + "/1")) return """
                    {"objectIdField":"objectid","fields":[{"name":"parentglobalid","type":"esriFieldTypeGUID"},{"name":"age","type":"esriFieldTypeInteger"}]}
                    """;
            if (path.equals(service + "/0/query")) return """
                    {"features":[{"attributes":{"objectid":1,"globalid":"{AB-1}","consent":"yes","foods":"maize,milk","CreationDate":1770000000000,"Creator":"ann"},
                                  "geometry":{"x":37.5,"y":0.5}}]}
                    """;
            if (path.equals(service + "/1/query")) return "{\"features\":[{\"attributes\":{\"parentglobalid\":\"{ab-1}\",\"age\":4}}]}";
            return null;
        };
        var s123 = new Survey123Connector(http(true), om, app(true));
        var cfg = config("SURVEY123", Map.of("owner", "me", "multiSelectFields", "foods"));
        var forms = s123.listForms(cfg);
        FormSchema schema = s123.schema(cfg, forms.get(0));
        assertEquals(List.of("_geometry:geopoint", "consent:select_one", "foods:select_multiple", "child:begin_repeat", "age:integer"),
                schema.fields().stream().map(f -> f.name() + ":" + f.type()).toList());
        var sub = fetch(s123, cfg, forms.get(0), null).get(0);
        assertEquals("ab-1", sub.externalId());
        assertEquals("maize milk", sub.values().get("foods").asString());
        assertEquals(4, sub.values().get("child").get(0).get("age").asInt());
        assertEquals("0.5 37.5 0 0", sub.values().get("_geometry").asString());
    }

    @Test
    void arcGisErrorsAreReportedEvenWithStatus200() {
        handler = r -> "{\"error\":{\"code\":498,\"message\":\"Invalid token\"}}";
        var s123 = new Survey123Connector(http(true), om, app(true));
        var e = assertThrows(SourceException.class, () -> s123.listForms(config("SURVEY123", Map.of("owner", "me"))));
        assertTrue(e.getMessage().contains("498"));
    }
}
