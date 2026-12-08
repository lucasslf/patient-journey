package br.com.oncotimeline.doctor;

import br.com.oncotimeline.documents.DocumentDtos;
import br.com.oncotimeline.domain.SexoPaciente;
import br.com.oncotimeline.timeline.ManualEvent;
import br.com.oncotimeline.timeline.ManualEventType;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Doctor-only API payloads for dashboard, clinical profile, and search. */
public final class DoctorDtos {

  private DoctorDtos() {
  }

  public record SlotUsage(
      int limit,
      long linkedPatients,
      long pendingInvites,
      long occupied,
      long available) {
  }

  public record PatientSummary(
      UUID id,
      String name,
      String accessStatus,
      Integer ageYears,
      SexoPaciente sex,
      String city,
      String informedDiagnosis,
      String validatedDiagnosis,
      String currentTreatment,
      long documentCount,
      long eventCount,
      long awaitingOptionalCheckCount,
      long eventsWithoutComplementCount,
      long activeAlertCount,
      Instant lastDocumentAt,
      Instant lastActivityAt,
      Instant createdAt,
      Instant dischargedAt) {
  }

  /** Explicit confirmation for discharge/relink; no free-text reason. */
  public record LinkChangeRequest(
      @NotNull(message = "Confirme a alteração do vínculo.")
      @AssertTrue(message = "Confirme a alteração do vínculo.")
      Boolean confirm) {
  }

  public record PatientList(
      List<PatientSummary> patients,
      long total,
      int page,
      int size,
      SlotUsage slots) {
  }

  public record ClinicalProfile(
      UUID id,
      String name,
      String accessStatus,
      LocalDate dateOfBirth,
      int ageYears,
      SexoPaciente sex,
      String phone,
      String email,
      String city,
      String informedDiagnosis,
      String validatedDiagnosis,
      String currentTreatment,
      String attendingDoctor,
      String referenceService,
      long documentCount,
      long eventCount,
      long awaitingOptionalCheckCount,
      long eventsWithoutComplementCount,
      long activeAlertCount,
      long relevantDocumentCount,
      long reportDocumentCount,
      Instant lastDocumentAt,
      Instant lastActivityAt,
      Instant createdAt,
      Instant updatedAt) {
  }

  /**
   * Full replacement of the two doctor-editable clinical-profile fields.
   * Null or blank clears a field. Current treatment is never derived from
   * manual events.
   */
  public record UpdateClinicalProfileRequest(
      @Size(max = 1000, message = "O diagnóstico validado é muito longo.")
      String validatedDiagnosis,
      @Size(max = 1000, message = "O tratamento atual é muito longo.")
      String currentTreatment) {
  }

  public record SearchEventItem(
      UUID id,
      UUID patientId,
      String patientName,
      ManualEventType eventType,
      LocalDate eventDate,
      String title,
      String doctorComplement,
      Instant doctorComplementedAt,
      Instant createdAt,
      Instant updatedAt) {

    public static SearchEventItem of(ManualEvent event) {
      return new SearchEventItem(
          event.getId(),
          event.getPatient().getId(),
          event.getPatient().getNome(),
          event.getEventType(),
          event.getEventDate(),
          event.getTitle(),
          event.getDoctorComplement(),
          event.getDoctorComplementedAt(),
          event.getCreatedAt(),
          event.getUpdatedAt());
    }
  }

  public record SearchEventList(
      List<SearchEventItem> events,
      long total,
      int page,
      int size) {
  }

  public record SearchResult(
      DocumentDtos.DoctorDocumentList documents,
      SearchEventList events) {
  }
}
