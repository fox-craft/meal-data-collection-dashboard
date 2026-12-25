package com.amilenafrica.icca.sync;

import com.amilenafrica.icca.source.KoboConnector;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SubmissionMapperTest {

    private final ObjectMapper om = new ObjectMapper();
    private final SubmissionMapper mapper = new SubmissionMapper(om, ZoneId.of("Africa/Nairobi"));

    private static SurveyContext ctx(String consent, List<String> points, List<String> shapes) {
        return new SurveyContext(1, 1, "conservancy", consent, false,
                Map.of("sensitive", List.of("yes"), "obs_type", List.of("carcass")), points, shapes);
    }

    private MappedSubmission map(SurveyContext ctx, String raw) {
        return mapper.map(ctx, KoboConnector.toSubmission(om, om.readTree(raw)));
    }

    @Test
    void flattensGroupsAndRepeatsAndExtractsFilters() {
        MappedSubmission m = map(ctx("consent", List.of("gps"), List.of()), """
            {"_id": 42, "_uuid": "u-1", "_submission_time": "2026-03-04T05:06:07", "_submitted_by": "enum1",
             "_geolocation": [null, null],
             "when/start_date": "2026-03-01", "where/conservancy": "CON05", "where/ward": "burat",
             "where/gps": "0.55 37.55 1200 5", "consent": "no",
             "results": [{"results/r_goal": "g3", "results/r_value": "12"}],
             "_validation_status": {"uid": "validation_status_approved", "label": "Approved"}}
            """);
        assertEquals("42", m.externalId());
        assertEquals(LocalDate.of(2026, 3, 1), m.eventDate());
        assertEquals("con05", m.unit());
        assertEquals("burat", m.ward());
        assertEquals(0.55, m.latitude(), 1e-9);
        assertEquals(37.55, m.longitude(), 1e-9);
        assertEquals("Approved", m.validationStatus());
        assertEquals("NO", m.consent());
        assertEquals("g3", m.data().get("results").get(0).get("r_goal").asString());
        assertFalse(m.sensitive());
    }

    @Test
    void usesGeoshapeCentroidAndFlagsSensitiveRecords() {
        MappedSubmission m = map(ctx(null, List.of(), List.of("site_polygon")), """
            {"_id": 7, "_submission_time": "2026-05-01T08:00:00", "obs_type": "carcass",
             "site_polygon": "1 37 0 0;1 38 0 0;2 38 0 0;2 37 0 0"}
            """);
        assertEquals(1.5, m.latitude(), 1e-9);
        assertEquals(37.5, m.longitude(), 1e-9);
        assertTrue(m.sensitive());
        assertNull(m.consent());                                    // the form asks no consent
        assertEquals(LocalDate.of(2026, 5, 1), m.eventDate());      // falls back to submission date (Nairobi time)
    }

    @Test
    void recordsWithoutAnAnswerToAConsentQuestionAreMarkedMissing() {
        assertEquals("MISSING", map(ctx("consent", List.of(), List.of()), "{\"_id\": 1}").consent());
        assertEquals("YES", map(ctx("consent", List.of(), List.of()), "{\"_id\": 1, \"consent\": \"OK\"}").consent());
    }
}
