package br.com.oncotimeline.documents;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** API payloads for documents. Patient and doctor views are separate types. */
public final class DocumentDtos {

  private DocumentDtos() {
  }

  public record CreateUploadRequest(
      @NotBlank(message = "Informe o nome do arquivo.")
      @Size(max = 255, message = "O nome do arquivo é muito longo.")
      String filename,
      @NotBlank(message = "Informe o tipo do arquivo.")
      @Size(max = 100, message = "O tipo do arquivo é muito longo.")
      String contentType,
      @Positive(message = "O tamanho do arquivo deve ser maior que zero.")
      long sizeBytes,
      @Size(max = 200, message = "O título é muito longo.")
      String title,
      DocumentCategory category,
      LocalDate documentDate) {
  }

  public record UpdateDocumentRequest(
      @Size(max = 200, message = "O título é muito longo.")
      String title,
      DocumentCategory category,
      LocalDate documentDate) {
  }

  public record ConfirmExtractionRequest(
      @Size(max = 200, message = "O título é muito longo.")
      String title,
      DocumentCategory category,
      LocalDate documentDate,
      Map<String, Object> objectiveData,
      @Valid @Size(max = 200, message = "Há resultados laboratoriais demais.")
      List<LabResultInput> labResults) {
  }

  public record DoctorValidationRequest(
      @Size(max = 200, message = "O título é muito longo.")
      String title,
      DocumentCategory category,
      LocalDate documentDate,
      Map<String, Object> objectiveData,
      Map<String, Object> doctorOnlyData,
      @Valid @Size(max = 200, message = "Há resultados laboratoriais demais.")
      List<LabResultInput> labResults) {
  }

  public record LabResultInput(
      @Size(max = 100, message = "O código do parâmetro é muito longo.")
      String parameterCode,
      @NotBlank(message = "Informe o nome do parâmetro laboratorial.")
      @Size(max = 200, message = "O nome do parâmetro é muito longo.")
      String parameterName,
      @Size(max = 100, message = "O valor laboratorial é muito longo.")
      String value,
      @Size(max = 200, message = "O valor laboratorial é muito longo.")
      String valueText,
      @Size(max = 50, message = "A unidade é muito longa.")
      String unit,
      @Size(max = 100, message = "O valor de referência é muito longo.")
      String referenceLow,
      @Size(max = 100, message = "O valor de referência é muito longo.")
      String referenceHigh,
      @Size(max = 200, message = "O texto de referência é muito longo.")
      String referenceText,
      LocalDate resultDate) {

    /** The shared (document-core) shape the normalizer consumes. */
    public br.com.oncotimeline.documents.LabResultInput toCore() {
      return new br.com.oncotimeline.documents.LabResultInput(
          parameterCode, parameterName, value, valueText, unit,
          referenceLow, referenceHigh, referenceText, resultDate);
    }
  }

  public record UploadCreated(
      DocumentSummary document,
      String uploadUrl,
      Instant uploadExpiresAt,
      Map<String, String> requiredHeaders) {
  }

  public record UploadUrl(
      UUID documentId,
      String uploadUrl,
      Instant uploadExpiresAt,
      Map<String, String> requiredHeaders) {
  }

  public record DownloadUrl(String url, Instant expiresAt) {
  }

  public record DocumentList(
      List<DocumentSummary> documents,
      long total,
      int page,
      int size) {
  }

  public record DocumentSummary(
      UUID id,
      UUID patientId,
      String title,
      DocumentCategory category,
      LocalDate documentDate,
      DocumentStatus status,
      String originalFilename,
      String contentType,
      long sizeBytes,
      Instant patientConfirmedAt,
      Instant createdAt,
      Instant updatedAt) {

    public static DocumentSummary of(Document document) {
      return new DocumentSummary(
          document.getId(),
          document.getPatient().getId(),
          document.getTitle(),
          document.getCategory(),
          document.getDocumentDate(),
          document.getStatus(),
          document.getOriginalFilename(),
          document.getContentType(),
          document.getSizeBytes(),
          document.getPatientConfirmedAt(),
          document.getCreatedAt(),
          document.getUpdatedAt());
    }
  }

  /**
   * Patient detail view. Doctor-only interpretation/conclusion, extraction
   * errors, and doctor validation metadata do not exist in this type.
   */
  public record PatientDocument(
      UUID id,
      UUID patientId,
      String title,
      DocumentCategory category,
      LocalDate documentDate,
      DocumentStatus status,
      String originalFilename,
      String contentType,
      long sizeBytes,
      Map<String, Object> objectiveData,
      List<LabResultView> labResults,
      Instant patientConfirmedAt,
      Instant createdAt,
      Instant updatedAt) {
  }

  public record DoctorDocument(
      UUID id,
      UUID patientId,
      String title,
      DocumentCategory category,
      LocalDate documentDate,
      DocumentStatus status,
      String originalFilename,
      String contentType,
      long sizeBytes,
      Map<String, Object> objectiveData,
      Map<String, Object> doctorOnlyData,
      List<LabResultView> labResults,
      String extractionError,
      Instant uploadedAt,
      Instant queuedAt,
      Instant extractedAt,
      Instant patientConfirmedAt,
      Instant doctorValidatedAt,
      UUID doctorValidatedBy,
      Instant createdAt,
      Instant updatedAt) {
  }

  public record LabResultView(
      UUID id,
      String parameterCode,
      String parameterName,
      BigDecimal valueNumeric,
      String valueText,
      String comparator,
      String unit,
      String originalValue,
      String originalUnit,
      BigDecimal referenceLow,
      BigDecimal referenceHigh,
      String referenceText,
      LocalDate resultDate) {

    public static LabResultView of(LabResult result) {
      return new LabResultView(
          result.getId(),
          result.getParameterCode(),
          result.getParameterName(),
          result.getValueNumeric(),
          result.getValueText(),
          result.getComparator(),
          result.getUnit(),
          result.getOriginalValue(),
          result.getOriginalUnit(),
          result.getReferenceLow(),
          result.getReferenceHigh(),
          result.getReferenceText(),
          result.getResultDate());
    }
  }
}
