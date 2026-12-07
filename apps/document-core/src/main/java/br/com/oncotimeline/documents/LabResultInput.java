package br.com.oncotimeline.documents;

import java.time.LocalDate;

/**
 * One objective laboratory row as supplied by a caller (patient/doctor
 * confirmation in the API, model extraction in the worker) before
 * normalization. Values stay strings so Brazilian decimal commas and
 * comparators ("&lt;0,5") survive until {@link LabResultNormalizer} parses
 * them. The API wraps this in a validated DTO; the worker fills it from the
 * structured model output.
 */
public record LabResultInput(
    String parameterCode,
    String parameterName,
    String value,
    String valueText,
    String unit,
    String referenceLow,
    String referenceHigh,
    String referenceText,
    LocalDate resultDate) {
}
