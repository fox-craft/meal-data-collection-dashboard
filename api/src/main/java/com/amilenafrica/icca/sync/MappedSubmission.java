package com.amilenafrica.icca.sync;

import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.time.OffsetDateTime;

public record MappedSubmission(String externalId, String uuid, OffsetDateTime submittedAt, LocalDate eventDate,
                               String submittedBy, String unit, String ward, String subcounty,
                               Double latitude, Double longitude, boolean sensitive, String validationStatus,
                               String consent, ObjectNode data) {}
