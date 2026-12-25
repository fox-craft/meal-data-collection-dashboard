package com.amilenafrica.icca.source;

import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

/**
 * Read-only access to one kind of survey platform. A connector turns the platform's payloads into the common
 * {@link SourceForm}, {@link FormSchema} and {@link CanonicalSubmission} shapes; nothing outside this package
 * knows which platform the data came from. To support another XLSForm based platform, add a connector.
 */
public interface SourceConnector {

    /** Value of data_source.type this connector serves. */
    String type();

    List<SourceForm> listForms(SourceConfig source);

    FormSchema schema(SourceConfig source, SourceForm form);

    /**
     * Streams submissions.
     *
     * @param since only submissions created at or after this instant; null = all
     */
    void fetchSubmissions(SourceConfig source, SourceForm form, Instant since, Consumer<CanonicalSubmission> sink);
}
