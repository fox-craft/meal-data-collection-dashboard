package com.amilenafrica.icca.source;

import tools.jackson.databind.node.ObjectNode;

import java.time.OffsetDateTime;

/**
 * A submission in the common format.
 *
 * <p>{@code values} holds answers keyed by XLSForm question name (a group path prefix such as "where/ward" is
 * allowed), repeats as arrays of objects, select_multiple as space separated codes, and geometry as
 * "lat lon alt accuracy" points joined by ";".
 *
 * @param externalId the platform's id for the submission (any string)
 * @param latitude   location the platform itself recorded for the submission, or null
 */
public record CanonicalSubmission(String externalId, String uuid, OffsetDateTime submittedAt, String submittedBy,
                                  String validationStatus, Double latitude, Double longitude, ObjectNode values) {}
