package br.com.oncotimeline.doctor;

import br.com.oncotimeline.alerts.LabAlertService;
import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.DocumentDtos;
import br.com.oncotimeline.documents.DocumentRepository;
import br.com.oncotimeline.documents.DocumentStatus;
import br.com.oncotimeline.domain.AtorTipo;
import br.com.oncotimeline.domain.AuditResultado;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.InviteStatus;
import br.com.oncotimeline.domain.InviteTokenRepository;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.privacy.PatientAccessGuard;
import br.com.oncotimeline.timeline.ManualEventRepository;
import br.com.oncotimeline.timeline.ManualEventType;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Doctor dashboard/clinical-profile/search API (Phase 3, slice 1).
 *
 * <p>Every read is scoped to patients linked to the authenticated doctor.
 * Audit metadata contains counts and changed-field names only, never search
 * text, diagnosis, treatment, event titles, or complements. Active lab
 * alert counts drive the Phase 4 red badge. Awaiting-check counts are optional spot-checks under
 * light validation, not a mandatory queue.
 */
@Service
public class DoctorPatientService {

  private static final ZoneId BRAZIL_ZONE = ZoneId.of("America/Sao_Paulo");
  private static final int MAX_PAGE = 1000;
  private static final List<DocumentStatus> OPTIONAL_CHECK_STATUSES =
      List.of(DocumentStatus.EXTRACTED, DocumentStatus.CONFIRMED);
  private static final Map<ManualEventType, List<String>> EVENT_SEARCH_TERMS = Map.ofEntries(
      Map.entry(ManualEventType.MEDICAL_CONSULTATION,
          List.of("consulta", "medical consultation")),
      Map.entry(ManualEventType.LAB_EXAM,
          List.of("exame laboratorial", "laboratorio", "lab exam")),
      Map.entry(ManualEventType.IMAGING_EXAM,
          List.of("exame de imagem", "imagem", "imaging")),
      Map.entry(ManualEventType.BIOPSY, List.of("biopsia", "biopsy")),
      Map.entry(ManualEventType.SURGERY, List.of("cirurgia", "surgery")),
      Map.entry(ManualEventType.CHEMOTHERAPY,
          List.of("quimioterapia", "quimio", "chemotherapy")),
      Map.entry(ManualEventType.RADIOTHERAPY, List.of("radioterapia", "radiotherapy")),
      Map.entry(ManualEventType.IMMUNOTHERAPY, List.of("imunoterapia", "immunotherapy")),
      Map.entry(ManualEventType.TARGETED_THERAPY,
          List.of("terapia alvo", "targeted therapy")),
      Map.entry(ManualEventType.HORMONE_THERAPY,
          List.of("hormonioterapia", "hormone therapy")),
      Map.entry(ManualEventType.BONE_MARROW_TRANSPLANT,
          List.of("transplante de medula", "transplante", "bone marrow transplant")),
      Map.entry(ManualEventType.HOSPITALIZATION, List.of("internacao", "hospitalization")),
      Map.entry(ManualEventType.HOSPITAL_DISCHARGE,
          List.of("alta hospitalar", "hospital discharge")),
      Map.entry(ManualEventType.TRANSFUSION, List.of("transfusao", "transfusion")),
      Map.entry(ManualEventType.PROCEDURE, List.of("procedimento", "procedure")));

  private final DoctorRepository doctorRepository;
  private final PatientRepository patientRepository;
  private final InviteTokenRepository inviteTokenRepository;
  private final DocumentRepository documentRepository;
  private final ManualEventRepository manualEventRepository;
  private final LabAlertService labAlertService;
  private final PatientAccessGuard patientAccessGuard;
  private final AuditService auditService;
  private final int maxSlotsPerDoctor;

  public DoctorPatientService(
      DoctorRepository doctorRepository,
      PatientRepository patientRepository,
      InviteTokenRepository inviteTokenRepository,
      DocumentRepository documentRepository,
      ManualEventRepository manualEventRepository,
      LabAlertService labAlertService,
      PatientAccessGuard patientAccessGuard,
      AuditService auditService,
      @Value("${app.invites.max-slots-per-doctor:5}") int maxSlotsPerDoctor) {
    this.doctorRepository = doctorRepository;
    this.patientRepository = patientRepository;
    this.inviteTokenRepository = inviteTokenRepository;
    this.documentRepository = documentRepository;
    this.manualEventRepository = manualEventRepository;
    this.labAlertService = labAlertService;
    this.patientAccessGuard = patientAccessGuard;
    this.auditService = auditService;
    this.maxSlotsPerDoctor = maxSlotsPerDoctor;
  }

  @Transactional
  public DoctorDtos.PatientList listPatients(
      UUID doctorUserId, String query, int page, int size) {
    validatePagination(page, size);
    validateQuery(query);
    Doctor doctor = findDoctor(doctorUserId);
    Page<Patient> result = patientRepository.searchByDoctorId(
        doctor.getId(), escapeLike(query), PageRequest.of(page, size));
    List<DoctorDtos.PatientSummary> patients =
        result.getContent().stream().map(this::summary).toList();
    auditService.registrar(AtorTipo.MEDICO, doctorUserId, "doctor_patient.list_read",
        "patient", null, null, Map.of("returned", patients.size()), AuditResultado.OK);
    return new DoctorDtos.PatientList(
        patients, result.getTotalElements(), page, size, slotUsage(doctor));
  }

  @Transactional
  public DoctorDtos.ClinicalProfile getClinicalProfile(UUID doctorUserId, UUID patientId) {
    Patient patient = findLinkedPatient(doctorUserId, patientId);
    DoctorDtos.ClinicalProfile profile = profile(patient);
    auditService.registrar(AtorTipo.MEDICO, doctorUserId, "doctor_patient.profile_read",
        "patient", patient.getId().toString(), patient, Map.of(), AuditResultado.OK);
    return profile;
  }

  @Transactional
  public DoctorDtos.ClinicalProfile updateClinicalProfile(
      UUID doctorUserId, UUID patientId, DoctorDtos.UpdateClinicalProfileRequest request) {
    Patient patient = findLinkedPatient(doctorUserId, patientId);
    String validatedDiagnosis = cleanOptional(request.validatedDiagnosis());
    String currentTreatment = cleanOptional(request.currentTreatment());
    List<String> changed = new ArrayList<>();
    if (!Objects.equals(patient.getDiagnosticoValidado(), validatedDiagnosis)) {
      patient.setDiagnosticoValidado(validatedDiagnosis);
      changed.add("validatedDiagnosis");
    }
    if (!Objects.equals(patient.getTratamentoAtual(), currentTreatment)) {
      patient.setTratamentoAtual(currentTreatment);
      changed.add("currentTreatment");
    }
    patientRepository.saveAndFlush(patient);
    auditService.registrar(AtorTipo.MEDICO, doctorUserId, "doctor_patient.profile_updated",
        "patient", patient.getId().toString(), patient,
        Map.of("changedFields", changed), AuditResultado.OK);
    return profile(patient);
  }

  @Transactional
  public DoctorDtos.SearchResult search(
      UUID doctorUserId,
      UUID patientId,
      String query,
      DocumentCategory category,
      DocumentStatus status,
      ManualEventType eventType,
      LocalDate fromDate,
      LocalDate toDate,
      int page,
      int size) {
    validatePagination(page, size);
    validateDateRange(fromDate, toDate);
    validateQuery(query);
    Doctor doctor = findDoctor(doctorUserId);
    Patient scopedPatient = patientId == null
        ? null
        : findLinkedPatient(doctor, patientId);
    String escapedQuery = escapeLike(query);
    List<String> treatmentEventTypes = treatmentEventTypes(query);
    PageRequest pageable = PageRequest.of(page, size);

    Page<br.com.oncotimeline.documents.Document> documentPage =
        documentRepository.searchForDoctor(
            doctor.getId(), patientId, escapedQuery,
            category == null ? null : category.name(),
            status == null ? null : status.name(),
            eventType == null ? null : eventType.name(),
            !treatmentEventTypes.isEmpty(), treatmentEventTypes,
            fromDate, toDate, pageable);
    DocumentDtos.DoctorDocumentList documents = new DocumentDtos.DoctorDocumentList(
        documentPage.getContent().stream()
            .map(document -> DocumentDtos.DoctorDocumentSummary.of(
                document, labAlertService.activeCountForDocument(document.getId())))
            .toList(),
        documentPage.getTotalElements(), page, size);

    // Category/status are document-only filters; applying them to events
    // would silently invent a meaning those records do not have.
    DoctorDtos.SearchEventList events;
    if (category != null || status != null) {
      events = new DoctorDtos.SearchEventList(List.of(), 0, page, size);
    } else {
      Page<br.com.oncotimeline.timeline.ManualEvent> eventPage =
          manualEventRepository.searchForDoctor(
              doctor.getId(), patientId, escapedQuery,
              eventType == null ? null : eventType.name(),
              !treatmentEventTypes.isEmpty(), treatmentEventTypes,
              fromDate, toDate, pageable);
      events = new DoctorDtos.SearchEventList(
          eventPage.getContent().stream().map(DoctorDtos.SearchEventItem::of).toList(),
          eventPage.getTotalElements(), page, size);
    }

    auditService.registrar(AtorTipo.MEDICO, doctorUserId, "doctor_search.read",
        "search", null, scopedPatient,
        Map.of(
            "documentsReturned", documents.documents().size(),
            "eventsReturned", events.events().size()),
        AuditResultado.OK);
    return new DoctorDtos.SearchResult(documents, events);
  }

  /**
   * Discharge/archive a linked patient. Frees the slot and ends doctor
   * clinical access immediately; deletes nothing and leaves every patient
   * right intact. Idempotent. Refused after consent revocation/deletion
   * request: those patients keep occupying the slot until purge, so
   * discharge cannot be used to evade that rule.
   */
  @Transactional
  public DoctorDtos.PatientSummary dischargePatient(
      UUID doctorUserId, UUID patientId, DoctorDtos.LinkChangeRequest request) {
    requireConfirmation(request);
    Doctor doctor = lockDoctor(doctorUserId);
    Patient patient = lockOwnPatient(doctor, patientId);
    if (patient.getDischargedAt() != null) {
      return summary(patient);
    }
    PatientAccessGuard.AccessStatus status = patientAccessGuard.status(patient);
    if (status != PatientAccessGuard.AccessStatus.ACTIVE) {
      throw new ApiException(HttpStatus.CONFLICT, "privacy_access_blocked",
          "Não é possível arquivar enquanto o acesso está bloqueado por privacidade; "
              + "a vaga permanece ocupada até a purga.");
    }
    patient.setDischargedAt(Instant.now());
    patient.setDischargedByDoctor(doctor);
    patientRepository.saveAndFlush(patient);
    auditService.registrar(AtorTipo.MEDICO, doctorUserId, "doctor_patient.discharged",
        "patient", patient.getId().toString(), patient,
        Map.of("slotFreed", true), AuditResultado.OK);
    return summary(patient);
  }

  /**
   * Relink a discharged patient to the same doctor only. Requires a free
   * slot and active consent with no deletion request; another doctor can
   * never claim the patient through discharge. Idempotent when active.
   */
  @Transactional
  public DoctorDtos.PatientSummary relinkPatient(
      UUID doctorUserId, UUID patientId, DoctorDtos.LinkChangeRequest request) {
    requireConfirmation(request);
    Doctor doctor = lockDoctor(doctorUserId);
    Patient patient = lockOwnPatient(doctor, patientId);
    if (patient.getDischargedAt() == null) {
      if (!patientAccessGuard.isActive(patient)) {
        throw new ApiException(HttpStatus.CONFLICT, "privacy_access_blocked",
            "O vínculo não pode ser reativado enquanto o acesso está bloqueado "
                + "por privacidade.");
      }
      return summary(patient);
    }
    if (!patientAccessGuard.hasProcessingConsent(patient)) {
      throw new ApiException(HttpStatus.CONFLICT, "privacy_access_blocked",
          "O vínculo só pode ser reativado com consentimento ativo e sem "
              + "solicitação de exclusão.");
    }
    if (slotUsage(doctor).occupied() >= maxSlotsPerDoctor) {
      throw new ApiException(HttpStatus.CONFLICT, "limite_vagas",
          "Você já ocupa as 5 vagas do piloto.");
    }
    patient.setDischargedAt(null);
    patient.setDischargedByDoctor(null);
    patientRepository.saveAndFlush(patient);
    auditService.registrar(AtorTipo.MEDICO, doctorUserId, "doctor_patient.relinked",
        "patient", patient.getId().toString(), patient,
        Map.of("slotOccupied", true), AuditResultado.OK);
    return summary(patient);
  }

  private void requireConfirmation(DoctorDtos.LinkChangeRequest request) {
    if (request == null || !Boolean.TRUE.equals(request.confirm())) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "confirmation_required",
          "Confirme a alteração do vínculo.");
    }
  }

  private Doctor lockDoctor(UUID doctorUserId) {
    Doctor doctor = findDoctor(doctorUserId);
    return doctorRepository.findByIdForUpdate(doctor.getId())
        .orElseThrow(() -> new IllegalStateException(
            "Doctor user without profile: " + doctorUserId));
  }

  private Patient lockOwnPatient(Doctor doctor, UUID patientId) {
    Patient patient = patientRepository.findByIdForUpdate(patientId)
        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "patient_not_found",
            "Paciente não encontrado."));
    if (!patient.getDoctor().getId().equals(doctor.getId())) {
      throw new ApiException(HttpStatus.FORBIDDEN, "access_denied",
          "Você não tem acesso a este recurso.");
    }
    return patient;
  }

  private DoctorDtos.SlotUsage slotUsage(Doctor doctor) {
    long linked = patientRepository.countByDoctorIdAndDischargedAtIsNull(doctor.getId());
    long pending = inviteTokenRepository.countByDoctorIdAndStatusAndExpiraEmAfter(
        doctor.getId(), InviteStatus.PENDENTE, Instant.now());
    long occupied = linked + pending;
    return new DoctorDtos.SlotUsage(
        maxSlotsPerDoctor, linked, pending, occupied,
        Math.max(0, maxSlotsPerDoctor - occupied));
  }

  private DoctorDtos.PatientSummary summary(Patient patient) {
    PatientAccessGuard.AccessStatus accessStatus = patientAccessGuard.status(patient);
    if (accessStatus != PatientAccessGuard.AccessStatus.ACTIVE) {
      // Minimal placeholder: identity + link/privacy state only. No
      // demographics, diagnosis, treatment, counts, alerts, or activity.
      // Discharged placeholders exist only so the same doctor can relink.
      return new DoctorDtos.PatientSummary(
          patient.getId(), patient.getNome(), accessStatus.name().toLowerCase(),
          null, null, null, null, null, null,
          0, 0, 0, 0, 0, null, null, patient.getCriadoEm(),
          patient.getDischargedAt());
    }
    Counts counts = counts(patient);
    return new DoctorDtos.PatientSummary(
        patient.getId(),
        patient.getNome(),
        "active",
        ageYears(patient),
        patient.getSexo(),
        patient.getCidade(),
        patient.getDiagnosticoInformado(),
        patient.getDiagnosticoValidado(),
        patient.getTratamentoAtual(),
        counts.documentCount(),
        counts.eventCount(),
        counts.awaitingOptionalCheckCount(),
        counts.eventsWithoutComplementCount(),
        counts.activeAlertCount(),
        counts.lastDocumentAt(),
        counts.lastActivityAt(),
        patient.getCriadoEm(),
        patient.getDischargedAt());
  }

  private DoctorDtos.ClinicalProfile profile(Patient patient) {
    Counts counts = counts(patient);
    return new DoctorDtos.ClinicalProfile(
        patient.getId(),
        patient.getNome(),
        "active",
        patient.getDataNascimento(),
        ageYears(patient),
        patient.getSexo(),
        patient.getTelefone(),
        patient.getEmail(),
        patient.getCidade(),
        patient.getDiagnosticoInformado(),
        patient.getDiagnosticoValidado(),
        patient.getTratamentoAtual(),
        patient.getMedicoAssistente(),
        patient.getServicoReferencia(),
        counts.documentCount(),
        counts.eventCount(),
        counts.awaitingOptionalCheckCount(),
        counts.eventsWithoutComplementCount(),
        counts.activeAlertCount(),
        documentRepository.countByPatientIdAndDoctorRelevantTrue(patient.getId()),
        documentRepository.countByPatientIdAndIncludeInReportTrue(patient.getId()),
        counts.lastDocumentAt(),
        counts.lastActivityAt(),
        patient.getCriadoEm(),
        patient.getAtualizadoEm());
  }

  private Counts counts(Patient patient) {
    UUID patientId = patient.getId();
    Instant lastDocumentAt = documentRepository
        .findFirstByPatientIdOrderByCreatedAtDescIdDesc(patientId)
        .map(document -> document.getCreatedAt())
        .orElse(null);
    Instant lastActivityAt = patient.getAtualizadoEm();
    lastActivityAt = later(lastActivityAt, documentRepository
        .findFirstByPatientIdOrderByUpdatedAtDescIdDesc(patientId)
        .map(document -> document.getUpdatedAt())
        .orElse(null));
    lastActivityAt = later(lastActivityAt, manualEventRepository
        .findFirstByPatientIdOrderByUpdatedAtDescIdDesc(patientId)
        .map(event -> event.getUpdatedAt())
        .orElse(null));
    return new Counts(
        documentRepository.countByPatientId(patientId),
        manualEventRepository.countByPatientId(patientId),
        documentRepository.countByPatientIdAndStatusInAndDoctorValidatedAtIsNull(
            patientId, OPTIONAL_CHECK_STATUSES),
        manualEventRepository.countByPatientIdAndDoctorComplementIsNull(patientId),
        labAlertService.activeCountForPatient(patientId),
        lastDocumentAt,
        lastActivityAt);
  }

  private record Counts(
      long documentCount,
      long eventCount,
      long awaitingOptionalCheckCount,
      long eventsWithoutComplementCount,
      long activeAlertCount,
      Instant lastDocumentAt,
      Instant lastActivityAt) {
  }

  private int ageYears(Patient patient) {
    return Math.max(0, Period.between(
        patient.getDataNascimento(), LocalDate.now(BRAZIL_ZONE)).getYears());
  }

  private Instant later(Instant left, Instant right) {
    if (right == null) {
      return left;
    }
    return left == null || right.isAfter(left) ? right : left;
  }

  private List<String> treatmentEventTypes(String query) {
    if (query == null || query.isBlank()) {
      return List.of();
    }
    String normalized = normalize(query);
    List<String> result = new ArrayList<>();
    EVENT_SEARCH_TERMS.forEach((type, terms) -> {
      if (terms.stream().anyMatch(normalized::contains)
          || normalized.contains(normalize(type.getLabel().replace('_', ' ')))) {
        result.add(type.name());
      }
    });
    return result;
  }

  private String normalize(String value) {
    return Normalizer.normalize(value, Normalizer.Form.NFD)
        .replaceAll("\\p{M}", "")
        .toLowerCase(Locale.ROOT)
        .trim();
  }

  private void validateQuery(String query) {
    if (query != null && query.trim().length() > 120) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_search_query",
          "A busca deve ter no máximo 120 caracteres.");
    }
  }

  private void validatePagination(int page, int size) {
    if (page < 0 || page > MAX_PAGE || size < 1 || size > 100) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_pagination",
          "Informe uma paginação válida.");
    }
  }

  private void validateDateRange(LocalDate fromDate, LocalDate toDate) {
    if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_date_range",
          "O período informado é inválido.");
    }
  }

  private String cleanOptional(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }

  private String escapeLike(String query) {
    if (query == null || query.isBlank()) {
      return null;
    }
    return query.trim()
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_");
  }

  private Doctor findDoctor(UUID doctorUserId) {
    return doctorRepository.findByUserId(doctorUserId)
        .orElseThrow(() -> new IllegalStateException(
            "Doctor user without profile: " + doctorUserId));
  }

  private Patient findLinkedPatient(UUID doctorUserId, UUID patientId) {
    return findLinkedPatient(findDoctor(doctorUserId), patientId);
  }

  private Patient findLinkedPatient(Doctor doctor, UUID patientId) {
    Patient patient = patientRepository.findById(patientId)
        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "patient_not_found",
            "Paciente não encontrado."));
    if (!patient.getDoctor().getId().equals(doctor.getId())) {
      throw new ApiException(HttpStatus.FORBIDDEN, "access_denied",
          "Você não tem acesso a este recurso.");
    }
    patientAccessGuard.requireDoctorAccess(patient);
    return patient;
  }
}
