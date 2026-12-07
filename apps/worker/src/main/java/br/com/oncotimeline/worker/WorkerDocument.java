package br.com.oncotimeline.worker;

import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.DocumentStatus;
import java.time.LocalDate;
import java.util.UUID;

/** The documents row fields the worker needs, read at claim time. */
public record WorkerDocument(
    UUID id,
    UUID patientId,
    DocumentCategory category,
    LocalDate documentDate,
    String contentType,
    long sizeBytes,
    String storageKey,
    String storageVersionId,
    DocumentStatus status) {
}
