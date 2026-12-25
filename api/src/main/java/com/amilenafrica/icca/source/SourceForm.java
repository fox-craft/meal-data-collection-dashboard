package com.amilenafrica.icca.source;

import java.util.Map;

/**
 * A form as listed by a platform.
 *
 * @param externalId      the platform's id for the form (any string)
 * @param submissionCount count reported by the platform, or null when it does not say
 * @param version         changes when the form definition changes; null = re-read every time
 * @param attributes      connector private values carried from listForms to the other calls
 */
public record SourceForm(String externalId, String name, boolean active, Integer submissionCount, String version,
                         Map<String, String> attributes) {}
