package br.com.oncotimeline.reports;

import java.time.LocalDate;
import java.util.List;

/** Immutable source data captured when a draft is generated. */
public record ReportSnapshot(
    String patientName,
    LocalDate periodStart,
    LocalDate periodEnd,
    int documentCount,
    int eventCount,
    int includedDocumentCount,
    int relevantDocumentCount,
    List<Item> items) {

  public record Item(LocalDate date, String label, String detail, String kind) {
  }
}
