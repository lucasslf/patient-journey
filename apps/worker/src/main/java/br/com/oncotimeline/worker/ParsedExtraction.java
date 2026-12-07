package br.com.oncotimeline.worker;

import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.LabResultNormalizer.NormalizedLabResult;
import java.time.LocalDate;
import java.util.List;

/**
 * Validated extraction, ready to persist. Objective data (patient-visible)
 * and doctor-only data (interpretation/conclusion) are already separated
 * into distinct JSON documents; lab rows are already normalized by the
 * shared document-core normalizer.
 */
public record ParsedExtraction(
    DocumentCategory category,
    LocalDate documentDate,
    String objectiveDataJson,
    String doctorOnlyDataJson,
    List<NormalizedLabResult> labResults,
    String legibility) {
}
