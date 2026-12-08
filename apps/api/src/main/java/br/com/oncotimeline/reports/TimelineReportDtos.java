package br.com.oncotimeline.reports;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Doctor-only report payloads. Never reuse these types in patient APIs. */
public final class TimelineReportDtos {

  private TimelineReportDtos() {
  }

  public record CreateReportRequest(LocalDate periodStart, LocalDate periodEnd) {
  }

  public record UpdateReportRequest(
      @NotBlank(message = "O texto do relatório não pode ficar vazio.")
      @Size(max = 200_000, message = "O texto do relatório é muito longo.")
      String editedContent,
      @NotNull(message = "Informe a versão do rascunho.")
      Long version) {
  }

  public record ReportSummary(
      UUID id,
      UUID patientId,
      String patientName,
      String title,
      LocalDate periodStart,
      LocalDate periodEnd,
      boolean edited,
      long version,
      Instant createdAt,
      Instant updatedAt) {

    public static ReportSummary of(TimelineReport report) {
      return new ReportSummary(
          report.getId(), report.getPatient().getId(), report.getPatient().getNome(),
          report.getTitle(), report.getPeriodStart(), report.getPeriodEnd(),
          !report.getEditedContent().equals(report.getGeneratedContent()),
          report.getVersion(), report.getCreatedAt(), report.getUpdatedAt());
    }
  }

  public record ReportView(
      UUID id,
      UUID patientId,
      String patientName,
      String title,
      LocalDate periodStart,
      LocalDate periodEnd,
      String generatedContent,
      String editedContent,
      boolean edited,
      int documentCount,
      int eventCount,
      int includedDocumentCount,
      int relevantDocumentCount,
      long version,
      Instant createdAt,
      Instant updatedAt) {
  }

  public record ReportList(List<ReportSummary> reports, long total) {
  }
}
