package com.amilenafrica.icca.source;

import com.amilenafrica.icca.config.AppProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * HTTP access for connectors. Source addresses are typed in by entity administrators, so the server refuses
 * private and local addresses (unless allowed by configuration), never follows redirects, and only follows
 * pagination links back to the configured host so that credentials cannot be sent elsewhere.
 */
@Component
public class SourceHttp {

    private final RestClient http;
    private final ObjectMapper json;
    private final boolean allowPrivate;

    public SourceHttp(RestClient.Builder builder, ObjectMapper json, AppProperties app) {
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String method) throws IOException {
                super.prepareConnection(connection, method);
                connection.setInstanceFollowRedirects(false);
            }
        };
        rf.setConnectTimeout(15_000);
        rf.setReadTimeout(120_000);
        this.http = builder.requestFactory(rf).build();
        this.json = json;
        this.allowPrivate = app.sync() != null && app.sync().allowPrivateHosts();
    }

    public void check(URI uri) {
        String scheme = uri.getScheme();
        if (uri.getHost() == null || !("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))) {
            throw new SourceException("Server address must be a full http(s) URL");
        }
        if (allowPrivate) return;
        if (!"https".equalsIgnoreCase(scheme)) throw new SourceException("Server address must use https");
        try {
            for (InetAddress a : InetAddress.getAllByName(uri.getHost())) {
                byte[] b = a.getAddress();
                boolean uniqueLocal = b.length == 16 && (b[0] & 0xfe) == 0xfc;
                if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
                        || a.isMulticastAddress() || uniqueLocal) {
                    throw new SourceException("Server address points to a private network, which is not allowed");
                }
            }
        } catch (UnknownHostException e) {
            throw new SourceException("Server address cannot be resolved: " + uri.getHost());
        }
    }

    /** A link returned by the server, re-anchored on the configured origin. */
    public static URI sameOrigin(String base, String link) {
        URI b = URI.create(base), l = URI.create(link);
        String path = l.getRawPath() == null ? "" : l.getRawPath();
        String query = l.getRawQuery() == null ? "" : "?" + l.getRawQuery();
        return URI.create(b.getScheme() + "://" + b.getRawAuthority() + path + query);
    }

    public JsonNode getJson(URI uri, Map<String, String> headers) {
        return parse(uri, get(uri, headers));
    }

    public byte[] get(URI uri, Map<String, String> headers) {
        check(uri);
        try {
            var res = http.get().uri(uri).headers(h -> headers.forEach(h::set)).retrieve().toEntity(byte[].class);
            return body(uri, res.getStatusCode().value(), res.getBody());
        } catch (RestClientResponseException e) {
            throw new SourceException(uri.getHost() + " returned HTTP " + e.getStatusCode().value());
        } catch (RestClientException e) {
            throw new SourceException("Could not reach " + uri.getHost(), e);
        }
    }

    public JsonNode postJson(URI uri, Object body) {
        check(uri);
        try {
            var res = http.post().uri(uri).contentType(MediaType.APPLICATION_JSON).body(json.writeValueAsBytes(body))
                    .retrieve().toEntity(byte[].class);
            return parse(uri, body(uri, res.getStatusCode().value(), res.getBody()));
        } catch (RestClientResponseException e) {
            throw new SourceException(uri.getHost() + " returned HTTP " + e.getStatusCode().value());
        } catch (RestClientException e) {
            throw new SourceException("Could not reach " + uri.getHost(), e);
        }
    }

    public JsonNode postForm(URI uri, Map<String, String> form) {
        check(uri);
        var body = new LinkedMultiValueMap<String, String>();
        form.forEach(body::add);
        try {
            var res = http.post().uri(uri).contentType(MediaType.APPLICATION_FORM_URLENCODED).body(body)
                    .retrieve().toEntity(byte[].class);
            return parse(uri, body(uri, res.getStatusCode().value(), res.getBody()));
        } catch (RestClientResponseException e) {
            throw new SourceException(uri.getHost() + " returned HTTP " + e.getStatusCode().value());
        } catch (RestClientException e) {
            throw new SourceException("Could not reach " + uri.getHost(), e);
        }
    }

    private static byte[] body(URI uri, int status, byte[] body) {
        if (status >= 300) throw new SourceException(uri.getHost() + " returned HTTP " + status + " (redirects are not followed)");
        if (body == null) throw new SourceException(uri.getHost() + " returned an empty response");
        return body;
    }

    private JsonNode parse(URI uri, byte[] body) {
        try {
            return json.readTree(body);
        } catch (RuntimeException e) {
            throw new SourceException(uri.getHost() + " did not return JSON; check the server address");
        }
    }

    public static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20"); }
}
