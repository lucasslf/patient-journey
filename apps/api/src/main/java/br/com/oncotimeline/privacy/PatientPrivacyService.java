package br.com.oncotimeline.privacy;

import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.auth.AuthAttemptLimiter;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.documents.Document;
import br.com.oncotimeline.documents.DocumentDtos;
import br.com.oncotimeline.documents.DocumentRepository;
import br.com.oncotimeline.documents.DocumentStatus;
import br.com.oncotimeline.documents.DocumentStorage;
import br.com.oncotimeline.documents.ExtractionQueue;
import br.com.oncotimeline.documents.LabResult;
import br.com.oncotimeline.documents.LabResultRepository;
import br.com.oncotimeline.documents.ObjectiveFieldPolicy;
import br.com.oncotimeline.domain.AtorTipo;
import br.com.oncotimeline.domain.AuditResultado;
import br.com.oncotimeline.domain.ConsentRecord;
import br.com.oncotimeline.domain.ConsentRecordRepository;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.RefreshTokenRepository;
import br.com.oncotimeline.domain.User;
import br.com.oncotimeline.domain.UserRepository;
import br.com.oncotimeline.termos.TermoConsentimentoService;
import br.com.oncotimeline.timeline.ManualEvent;
import br.com.oncotimeline.timeline.ManualEventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Patient LGPD rights: export/portability, consent revocation/re-consent,
 * and deletion request.
 *
 * <p>Export is structurally patient-blind: doctor-only extraction data,
 * alerts, reports, review/report flags, validated
 * diagnosis/current treatment, internal storage/enqueue fields, and secrets
 * have no DTO field. Objective JSON is additionally sanitized recursively as
 * defense in depth. Lawyer review must still confirm the LGPD access/export
 * scope for doctor-authored material before pilot; this slice does not
 * silently change the product guardrail.
 */
@Service
public class PatientPrivacyService {

  // Page size for export fetching (M15): exports page through ALL rows
  // instead of hard-failing above a cap; the manifest reports completeness.
  static final int MAX_EXPORT_DOCUMENTS = 1000;
  static final int MAX_EXPORT_EVENTS = 1000;
  static final String DELETE_CONFIRMATION = "EXCLUIR MINHA CONTA";

  private final PatientRepository patientRepository;
  private final UserRepository userRepository;
  private final ConsentRecordRepository consentRecordRepository;
  private final RefreshTokenRepository refreshTokenRepository;
  private final DocumentRepository documentRepository;
  private final LabResultRepository labResultRepository;
  private final ManualEventRepository manualEventRepository;
  private final DocumentStorage documentStorage;
  private final ExtractionQueue extractionQueue;
  private final TermoConsentimentoService termoService;
  private final PasswordEncoder passwordEncoder;
  private final AuthAttemptLimiter attemptLimiter;
  private final AuditService auditService;
  private final ObjectMapper objectMapper;
  private final String privacyContactEmail;

  @PersistenceContext
  private EntityManager entityManager;

  public PatientPrivacyService(
      PatientRepository patientRepository,
      UserRepository userRepository,
      ConsentRecordRepository consentRecordRepository,
      RefreshTokenRepository refreshTokenRepository,
      DocumentRepository documentRepository,
      LabResultRepository labResultRepository,
      ManualEventRepository manualEventRepository,
      DocumentStorage documentStorage,
      ExtractionQueue extractionQueue,
      TermoConsentimentoService termoService,
      PasswordEncoder passwordEncoder,
      AuthAttemptLimiter attemptLimiter,
      AuditService auditService,
      ObjectMapper objectMapper,
      @Value("${app.privacy.contact-email:}") String privacyContactEmail) {
    this.patientRepository = patientRepository;
    this.userRepository = userRepository;
    this.consentRecordRepository = consentRecordRepository;
    this.refreshTokenRepository = refreshTokenRepository;
    this.documentRepository = documentRepository;
    this.labResultRepository = labResultRepository;
    this.manualEventRepository = manualEventRepository;
    this.documentStorage = documentStorage;
    this.extractionQueue = extractionQueue;
    this.termoService = termoService;
    this.passwordEncoder = passwordEncoder;
    this.attemptLimiter = attemptLimiter;
    this.auditService = auditService;
    this.objectMapper = objectMapper;
    this.privacyContactEmail = privacyContactEmail == null ? "" : privacyContactEmail.trim();
  }

  @Transactional(readOnly = true)
  public PrivacyDtos.PrivacyStatus status(UUID patientUserId) {
    return status(findPatient(patientUserId));
  }

  @Transactional
  public PrivacyDtos.DataExport exportData(UUID patientUserId) {
    Patient patient = findPatient(patientUserId);
    long documentCount = documentRepository.countByPatientId(patient.getId());
    long eventCount = manualEventRepository.countByPatientId(patient.getId());
    long labCount = labResultRepository.countByPatientId(patient.getId());

    List<Document> documents = new ArrayList<>();
    for (int page = 0; ; page++) {
      List<Document> chunk = documentRepository
          .findByPatientIdOrderByCreatedAtAscIdAsc(
              patient.getId(), PageRequest.of(page, MAX_EXPORT_DOCUMENTS));
      documents.addAll(chunk);
      if (chunk.size() < MAX_EXPORT_DOCUMENTS) {
        break;
      }
    }
    List<ManualEvent> events = new ArrayList<>();
    for (int page = 0; ; page++) {
      List<ManualEvent> chunk = manualEventRepository
          .findByPatientIdOrderByEventDateAscCreatedAtAscIdAsc(
              patient.getId(), PageRequest.of(page, MAX_EXPORT_EVENTS))
          .getContent();
      events.addAll(chunk);
      if (chunk.size() < MAX_EXPORT_EVENTS) {
        break;
      }
    }

    Map<UUID, List<LabResult>> labsByDocument = new java.util.HashMap<>();
    for (int from = 0; from < documents.size(); from += MAX_EXPORT_DOCUMENTS) {
      List<UUID> ids = documents.subList(
              from, Math.min(documents.size(), from + MAX_EXPORT_DOCUMENTS))
          .stream().map(Document::getId).toList();
      labResultRepository.findByDocumentIdIn(ids).stream()
          .sorted(Comparator.comparing(LabResult::getParameterName)
              .thenComparing(LabResult::getId))
          .forEach(result -> labsByDocument
              .computeIfAbsent(result.getDocument().getId(), k -> new ArrayList<>())
              .add(result));
    }

    List<PrivacyDtos.DocumentExport> documentExports = documents.stream()
        .map(document -> documentExport(document, labsByDocument.getOrDefault(
            document.getId(), List.of())))
        .toList();
    List<PrivacyDtos.EventExport> eventExports = events.stream()
        .map(event -> new PrivacyDtos.EventExport(
            event.getId(), event.getEventType(), event.getEventDate(), event.getTitle(),
            event.getDoctorComplement(), event.getDoctorComplementedAt(),
            event.getCreatedAt(), event.getUpdatedAt()))
        .toList();
    List<ConsentRecord> consents = consentRecordRepository
        .findByPatientIdOrderByConcedidoEmAscIdAsc(patient.getId());

    PrivacyDtos.DataExport export = new PrivacyDtos.DataExport(
        Instant.now(),
        new PrivacyDtos.Account(
            patient.getUser().getId(), patient.getUser().getEmail(),
            patient.getUser().getPapel(), patient.getUser().getCriadoEm(),
            patient.getUser().getUltimoLoginEm()),
        new PrivacyDtos.Profile(
            patient.getId(), patient.getNome(), patient.getDataNascimento(),
            patient.getSexo(), patient.getTelefone(), patient.getEmail(),
            patient.getCidade(), patient.getDiagnosticoInformado(),
            patient.getMedicoAssistente(), patient.getServicoReferencia(),
            patient.getCriadoEm(), patient.getAtualizadoEm()),
        new PrivacyDtos.LinkedDoctor(
            patient.getDoctor().getId(), patient.getDoctor().getNome(),
            patient.getDoctor().getCrm(), patient.getDoctor().getCrmUf(),
            patient.getDischargedAt()),
        consents.stream().map(consent -> new PrivacyDtos.Consent(
            consent.getId(), consent.getVersaoTermo(), consent.getTextoHash(),
            consent.getConcedidoEm(), consent.getRevogadoEm())).toList(),
        documentExports,
        eventExports,
        timeline(documents, events),
        status(patient),
        new PrivacyDtos.ExportManifest(
            documents.size(), events.size(), labCount,
            documents.size() == documentCount && events.size() == eventCount));

    auditService.registrar(AtorTipo.PACIENTE, patientUserId, "privacy.data_exported",
        "patient_data_export", null, patient,
        Map.of(
            "documentCount", documents.size(),
            "eventCount", events.size(),
            "labResultCount", labCount,
            "consentCount", consents.size()),
        AuditResultado.OK);
    return export;
  }

  @Transactional
  public PrivacyDtos.PrivacyStatus revokeConsent(UUID patientUserId) {
    Patient patient = lockPatient(patientUserId);
    requireNoDeletion(patient);
    consentRecordRepository.findByPatientIdAndRevogadoEmIsNull(patient.getId())
        .ifPresent(consent -> {
          consent.setRevogadoEm(Instant.now());
          consentRecordRepository.saveAndFlush(consent);
          auditService.registrar(AtorTipo.PACIENTE, patientUserId,
              "consentimento.revogado", "consentimento", consent.getId().toString(),
              patient, Map.of("termVersion", consent.getVersaoTermo()),
              AuditResultado.OK);
        });
    return status(patient);
  }

  @Transactional
  public PrivacyDtos.PrivacyStatus reconsent(
      UUID patientUserId, PrivacyDtos.ReconsentRequest request) {
    Patient patient = lockPatient(patientUserId);
    requireNoDeletion(patient);
    if (!Boolean.TRUE.equals(request.aceito())
        || !termoService.getVersao().equals(request.versaoTermo())
        || !termoService.getHash().equals(request.textoHash())) {
      throw new ApiException(HttpStatus.BAD_REQUEST, "consentimento_invalido",
          "É necessário aceitar o termo de consentimento vigente para continuar.");
    }
    if (consentRecordRepository.findByPatientIdAndRevogadoEmIsNull(patient.getId()).isEmpty()) {
      ConsentRecord consent = new ConsentRecord();
      consent.setPatient(patient);
      consent.setVersaoTermo(request.versaoTermo());
      consent.setTextoHash(request.textoHash());
      consent.setConcedidoEm(Instant.now());
      consentRecordRepository.saveAndFlush(consent);
      // Fetch one past the cap so truncation is visible in audit instead
      // of silent (H8); the stale-extraction reaper picks up the rest.
      List<UUID> requeueCandidates = documentRepository
          .findByPatientIdAndStatusInOrderByCreatedAtAscIdAsc(
              patient.getId(),
              List.of(DocumentStatus.RECEIVED, DocumentStatus.QUEUED,
                  DocumentStatus.PROCESSING),
              PageRequest.of(0, MAX_EXPORT_DOCUMENTS + 1))
          .stream().map(Document::getId).toList();
      boolean requeueTruncated = requeueCandidates.size() > MAX_EXPORT_DOCUMENTS;
      List<UUID> requeueIds = requeueTruncated
          ? requeueCandidates.subList(0, MAX_EXPORT_DOCUMENTS)
          : requeueCandidates;
      auditService.registrar(AtorTipo.PACIENTE, patientUserId,
          "consentimento.concedido", "consentimento", consent.getId().toString(),
          patient, Map.of(
              "termVersion", consent.getVersaoTermo(), "reconsent", true,
              "requeuedDocumentCount", requeueIds.size(),
              "requeueTruncated", requeueTruncated),
          AuditResultado.OK);
      // Enqueue only after consent commits; otherwise the worker privacy
      // guard could consume the message before it can see active consent.
      Runnable enqueue = () -> requeueIds.forEach(extractionQueue::enqueue);
      if (TransactionSynchronizationManager.isSynchronizationActive()) {
        TransactionSynchronizationManager.registerSynchronization(
            new TransactionSynchronization() {
              @Override
              public void afterCommit() {
                enqueue.run();
              }
            });
      } else {
        enqueue.run();
      }
    }
    return status(patient);
  }

  @Transactional
  public PrivacyDtos.DeletionRequested requestDeletion(
      UUID patientUserId, PrivacyDtos.DeleteAccountRequest request) {
    Patient patient = lockPatient(patientUserId);
    if (patient.getDeletionRequestedAt() != null) {
      return new PrivacyDtos.DeletionRequested(
          patient.getDeletionRequestedAt(), patient.getPurgeAfter());
    }
    if (!DELETE_CONFIRMATION.equals(request.confirmacao() == null
        ? "" : request.confirmacao().trim())) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "deletion_confirmation_invalid",
          "Digite EXCLUIR MINHA CONTA para confirmar.");
    }
    // Session lock before the password check, then refresh: a password
    // change or refresh racing deletion must serialize, and the check
    // must run against the current hash, not a stale snapshot (M11).
    User lockedUser = userRepository.findByIdForUpdate(patientUserId)
        .orElseThrow(() -> new IllegalStateException(
            "Patient user without account: " + patientUserId));
    entityManager.refresh(lockedUser);
    // Deletion password check is throttled like password change (lows).
    var reservation = attemptLimiter.reserve(
        java.util.List.of(AuthAttemptLimiter.passwordChangeUser(patientUserId)));
    if (!passwordEncoder.matches(request.senha(), lockedUser.getSenhaHash())) {
      throw new ApiException(HttpStatus.UNAUTHORIZED, "credenciais_invalidas",
          "Senha inválida.");
    }
    attemptLimiter.release(reservation);
    Instant now = Instant.now();
    Instant purgeAfter = now.plus(Duration.ofDays(30));
    patient.setDeletionRequestedAt(now);
    patient.setPurgeAfter(purgeAfter);
    patient.setPurgeStartedAt(null);
    patientRepository.saveAndFlush(patient);
    lockedUser.setAtivo(false);
    userRepository.saveAndFlush(lockedUser);
    refreshTokenRepository.revokeAllForUser(lockedUser.getId(), now);
    auditService.registrar(AtorTipo.PACIENTE, patientUserId,
        "account.deletion_requested", "account", null, patient,
        Map.of("purgeAfterDays", 30), AuditResultado.OK);
    return new PrivacyDtos.DeletionRequested(now, purgeAfter);
  }

  private PrivacyDtos.DocumentExport documentExport(
      Document document, List<LabResult> labResults) {
    boolean originalAvailable = document.getUploadedAt() != null
        && document.getStatus() != DocumentStatus.PENDING_UPLOAD
        && document.getStatus() != DocumentStatus.UPLOAD_EXPIRED;
    PrivacyDtos.OriginalDownload download = null;
    if (originalAvailable) {
      try {
        DocumentStorage.PresignedDownload presigned = documentStorage.createDownloadUrl(
            document.getStorageKey(), document.getStorageVersionId(),
            document.getOriginalFilename(), document.getContentType());
        download = new PrivacyDtos.OriginalDownload(presigned.url(), presigned.expiresAt());
      } catch (ApiException exception) {
        if (!"storage_unavailable".equals(exception.getCodigo())) {
          throw exception;
        }
        originalAvailable = false;
      }
    }
    return new PrivacyDtos.DocumentExport(
        document.getId(), document.getTitle(), document.getCategory(),
        document.getDocumentDate(), document.getStatus(), document.getOriginalFilename(),
        document.getContentType(), document.getSizeBytes(),
        sanitizeObjectiveData(document.getObjectiveData()),
        labResults.stream().map(DocumentDtos.LabResultView::of).toList(),
        document.getPatientConfirmedAt(), document.getCreatedAt(), document.getUpdatedAt(),
        originalAvailable, download);
  }

  private List<PrivacyDtos.TimelineExportItem> timeline(
      List<Document> documents, List<ManualEvent> events) {
    List<PrivacyDtos.TimelineExportItem> items = new ArrayList<>();
    documents.stream()
        .filter(document -> document.getDocumentDate() != null
            && document.getStatus() != DocumentStatus.PENDING_UPLOAD
            && document.getStatus() != DocumentStatus.UPLOAD_EXPIRED)
        .forEach(document -> items.add(new PrivacyDtos.TimelineExportItem(
            document.getId(), "upload", document.getDocumentDate(),
            document.getCategory() == null ? "document" : document.getCategory().getLabel(),
            document.getTitle(), document.getId(), document.getCategory(),
            document.getStatus(), document.getCreatedAt())));
    events.forEach(event -> items.add(new PrivacyDtos.TimelineExportItem(
        event.getId(), "manual", event.getEventDate(), event.getEventType().getLabel(),
        event.getTitle(), null, null, null, event.getCreatedAt())));
    items.sort(Comparator.comparing(PrivacyDtos.TimelineExportItem::date)
        .thenComparing(PrivacyDtos.TimelineExportItem::createdAt,
            Comparator.nullsLast(Comparator.naturalOrder()))
        .thenComparing(PrivacyDtos.TimelineExportItem::origin)
        .thenComparing(item -> item.id().toString()));
    return List.copyOf(items);
  }

  private PrivacyDtos.PrivacyStatus status(Patient patient) {
    List<ConsentRecord> consents = consentRecordRepository
        .findByPatientIdOrderByConcedidoEmAscIdAsc(patient.getId());
    ConsentRecord latest = consents.isEmpty() ? null : consents.get(consents.size() - 1);
    boolean active = latest != null && latest.getRevogadoEm() == null;
    boolean configured = !privacyContactEmail.isBlank();
    return new PrivacyDtos.PrivacyStatus(
        active,
        latest == null ? null : latest.getVersaoTermo(),
        latest == null ? null : latest.getConcedidoEm(),
        latest == null ? null : latest.getRevogadoEm(),
        patient.getDeletionRequestedAt(),
        patient.getPurgeAfter(),
        patient.getDischargedAt(),
        configured ? privacyContactEmail : null,
        configured);
  }

  private Map<String, Object> sanitizeObjectiveData(String json) {
    try {
      Map<String, Object> parsed = objectMapper.readValue(
          json == null || json.isBlank() ? "{}" : json,
          new TypeReference<Map<String, Object>>() { });
      return sanitizeMap(parsed);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Stored objective data JSON is invalid", exception);
    }
  }

  private Map<String, Object> sanitizeMap(Map<String, Object> input) {
    Map<String, Object> output = new LinkedHashMap<>();
    input.forEach((key, value) -> {
      if (!ObjectiveFieldPolicy.isDoctorOnlyName(key)) {
        output.put(key, sanitizeValue(value));
      }
    });
    return output;
  }

  private Object sanitizeValue(Object value) {
    if (value instanceof Map<?, ?> map) {
      Map<String, Object> nested = new LinkedHashMap<>();
      map.forEach((key, nestedValue) -> {
        String stringKey = String.valueOf(key);
        if (!ObjectiveFieldPolicy.isDoctorOnlyName(stringKey)) {
          nested.put(stringKey, sanitizeValue(nestedValue));
        }
      });
      return nested;
    }
    if (value instanceof List<?> list) {
      return list.stream()
          .filter(item -> !(item instanceof Map<?, ?> map
              && map.get("name") instanceof String label
              && ObjectiveFieldPolicy.isDoctorOnlyName(label)))
          .map(this::sanitizeValue)
          .toList();
    }
    return value;
  }


  private void requireNoDeletion(Patient patient) {
    if (patient.getDeletionRequestedAt() != null) {
      throw new ApiException(HttpStatus.CONFLICT, "account_deletion_requested",
          "A exclusão desta conta já foi solicitada.");
    }
  }

  /**
   * M1: discharge/relink lock the patient row before reading consent
   * state; privacy mutations must take the same lock before changing it,
   * otherwise revoke-vs-discharge precedence and relink-vs-revoke can
   * both commit against stale consent state.
   */
  private Patient lockPatient(UUID patientUserId) {
    return patientRepository.findByUserIdForUpdate(patientUserId)
        .orElseThrow(() -> new IllegalStateException(
            "Patient user without profile: " + patientUserId));
  }

  private Patient findPatient(UUID patientUserId) {
    return patientRepository.findByUserId(patientUserId)
        .orElseThrow(() -> new IllegalStateException(
            "Patient user without profile: " + patientUserId));
  }
}
