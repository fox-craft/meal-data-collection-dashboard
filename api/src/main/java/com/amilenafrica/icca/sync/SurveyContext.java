package com.amilenafrica.icca.sync;

import java.util.List;
import java.util.Map;

/** What the mapper needs to know about a survey to turn a submission into a row. */
public record SurveyContext(long id, long entityId, String unitField, String consentField, boolean restricted,
                            Map<String, List<String>> sensitiveRules, List<String> geopointFields, List<String> geoshapeFields) {}
