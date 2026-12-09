package br.com.oncotimeline.alerts;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Doctor-only alert payloads. No patient DTO references these types. */
public final class LabAlertDtos {

  private LabAlertDtos() {
  }

  public record LabAlertView(
      UUID id,
      UUID patientId,
      String patientName,
      UUID documentId,
      String documentTitle,
      LocalDate documentDate,
      UUID labResultId,
      String ruleCode,
      String parameterCode,
      String parameterName,
      BigDecimal valueNumeric,
      String comparator,
      String unit,
      BigDecimal thresholdNumeric,
      LabAlertStatus status,
      LabAlertSourceState sourceState,
      boolean needsDoctorReview,
      String reviewReason,
      String extractionLegibility,
      String originalUnit,
      LocalDate resultDate,
      Instant createdAt,
      Instant updatedAt,
      Instant acknowledgedAt,
      UUID acknowledgedBy,
      Instant resolvedAt,
      UUID resolvedBy,
      LabAlertResolutionReason resolutionReason) {

    public static LabAlertView of(LabAlert alert) {
      return new LabAlertView(
          alert.getId(),
          alert.getPatient().getId(),
          alert.getPatient().getNome(),
          alert.getDocument().getId(),
          alert.getDocument().getTitle(),
          alert.getDocument().getDocumentDate(),
          alert.getLabResult() == null ? null : alert.getLabResult().getId(),
          alert.getRuleCode(),
          alert.getParameterCode(),
          alert.getParameterName(),
          alert.getValueNumeric(),
          alert.getComparator(),
          alert.getUnit(),
          alert.getThresholdNumeric(),
          alert.getStatus(),
          alert.getSourceState(),
          alert.isNeedsDoctorReview(),
          alert.getReviewReason(),
          alert.getExtractionLegibility(),
          alert.getOriginalUnit(),
          alert.getResultDate(),
          alert.getCreatedAt(),
          alert.getUpdatedAt(),
          alert.getAcknowledgedAt(),
          alert.getAcknowledgedBy() == null ? null : alert.getAcknowledgedBy().getId(),
          alert.getResolvedAt(),
          alert.getResolvedBy() == null ? null : alert.getResolvedBy().getId(),
          alert.getResolutionReason());
    }
  }

  public record LabAlertList(
      List<LabAlertView> alerts,
      long activeCount) {
  }
}
