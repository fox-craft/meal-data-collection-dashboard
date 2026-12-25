package com.amilenafrica.icca.sync;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

/**
 * Optional per-form defaults, keyed by XLSForm form_id (templates/survey-templates.json): dashboard data points,
 * restricted forms, rules that mark a record sensitive, and fields known not to be personal information.
 * Forms without a template work too; they get generic defaults.
 */
@Component
public class SurveyTemplates {

    public record Metric(String key, String label, String field, String kind, String unit) {}

    public record Template(List<Metric> metrics, boolean restricted, Map<String, List<String>> sensitiveWhen, List<String> notPersonal) {}

    private static final Template NONE = new Template(List.of(), false, null, null);
    private final Map<String, Template> byForm;

    public SurveyTemplates(ObjectMapper mapper) throws IOException {
        try (InputStream in = new ClassPathResource("templates/survey-templates.json").getInputStream()) {
            byForm = mapper.readerFor(new TypeReference<Map<String, Template>>() {})
                    .without(tools.jackson.databind.DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                    .readValue(in);
        }
    }

    public Template forForm(String formId) {
        return formId == null ? NONE : byForm.getOrDefault(formId, NONE);
    }
}
