package br.com.oncotimeline.privacy;

import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.DocumentDtos;
import br.com.oncotimeline.documents.DocumentStatus;
import br.com.oncotimeline.domain.PapelUsuario;
import br.com.oncotimeline.domain.SexoPaciente;
import br.com.oncotimeline.timeline.ManualEventType;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Patient-only LGPD payloads. Doctor-only material has no field here. */
public final class PrivacyDtos {

  private PrivacyDtos() {
  }

  public record PrivacyStatus(
      boolean consentActive,
      String consentTermVersion,
      Instant consentGrantedAt,
      Instant consentRevokedAt,
      Instant deletionRequestedAt,
      Instant purgeAfter,
      Instant dischargedAt,
      String privacyContactEmail,
      boolean privacyContactConfigured) {
  }

  public record ReconsentRequest(
      @NotBlank(message = "Informe a versão do termo.") String versaoTermo,
      @NotBlank(message = "Informe o hash do termo.") String textoHash,
      @NotNull(message = "É necessário aceitar o termo de consentimento.")
      @AssertTrue(message = "É necessário aceitar o termo de consentimento.")
      Boolean aceito) {
  }

  public record DeleteAccountRequest(
      @NotBlank(message = "Informe sua senha para confirmar.") String senha,
      @NotBlank(message = "Digite a confirmação de exclusão.") String confirmacao) {
  }

  public record DeletionRequested(Instant deletionRequestedAt, Instant purgeAfter) {
  }

  public record DataExport(
      Instant exportedAt,
      Account account,
      Profile profile,
      LinkedDoctor linkedDoctor,
      List<Consent> consents,
      List<DocumentExport> documents,
      List<EventExport> manualEvents,
      List<TimelineExportItem> timeline,
      PrivacyStatus privacy,
      ExportManifest manifest) {
  }

  /** Honest completeness manifest: counts exported vs stored (M15). */
  public record ExportManifest(
      long documentCount, long eventCount, long labResultCount, boolean complete) {
  }

  public record Account(
      UUID userId,
      String email,
      PapelUsuario role,
      Instant createdAt,
      Instant lastLoginAt) {
  }

  public record Profile(
      UUID patientId,
      String name,
      LocalDate dateOfBirth,
      SexoPaciente sex,
      String phone,
      String email,
      String city,
      String informedDiagnosis,
      String attendingDoctor,
      String referenceService,
      Instant createdAt,
      Instant updatedAt) {
  }

  public record LinkedDoctor(
      UUID id, String name, String crm, String crmUf, Instant dischargedAt) {
  }

  public record Consent(
      UUID id,
      String termVersion,
      String textHash,
      Instant grantedAt,
      Instant revokedAt) {
  }

  public record OriginalDownload(String url, Instant expiresAt) {
  }

  public record DocumentExport(
      UUID id,
      String title,
      DocumentCategory category,
      LocalDate documentDate,
      DocumentStatus status,
      String originalFilename,
      String contentType,
      long sizeBytes,
      Map<String, Object> objectiveData,
      List<DocumentDtos.LabResultView> labResults,
      Instant patientConfirmedAt,
      Instant createdAt,
      Instant updatedAt,
      boolean originalAvailable,
      OriginalDownload originalDownload) {
  }

  public record EventExport(
      UUID id,
      ManualEventType eventType,
      LocalDate eventDate,
      String title,
      // Patient-visible factual complement shown on the shared timeline;
      // omitting it from the export was M15. Doctor-only material stays out.
      String doctorComplement,
      Instant doctorComplementedAt,
      Instant createdAt,
      Instant updatedAt) {
  }

  public record TimelineExportItem(
      UUID id,
      String origin,
      LocalDate date,
      String type,
      String title,
      UUID documentId,
      DocumentCategory documentCategory,
      DocumentStatus documentStatus,
      Instant createdAt) {
  }
}
