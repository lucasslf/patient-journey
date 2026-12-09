package br.com.oncotimeline.documents;

import br.com.oncotimeline.alerts.LabAlertService;
import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.domain.AtorTipo;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.privacy.PatientAccessGuard;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Documents foundation (Phase 1, slice 1).
 *
 * <p>Light validation is the provisional default while the doctors' answers
 * are pending: the patient confirms extracted objective data and it becomes
 * usable immediately; the linked doctor may validate/correct later. There is
 * no mandatory review queue in this slice.
 */
@Service
public class DocumentService {

  private static final ZoneId BRAZIL_ZONE = ZoneId.of("America/Sao_Paulo");
  private static final Duration CLEANUP_LEASE = Duration.ofHours(1);
  private static final long DATABASE_MAX_SIZE_BYTES = 26_214_400L;
  private static final int MAX_OBJECTIVE_DATA_BYTES = 65_536;
  private static final Map<String, String> CONTENT_TYPE_BY_EXTENSION = Map.of(
      "pdf", "application/pdf",
      "jpg", "image/jpeg",
      "jpeg", "image/jpeg",
      "png", "image/png",
      "webp", "image/webp");
  // HEIC/HEIF are deliberately not accepted: the extraction model's image
  // input does not take them, so accepting them would strand iPhone photos
  // in a failed extraction. The patient PWA restricts its file picker to
  // the types above, which makes iOS offer a JPEG conversion instead.

  private final DocumentRepository documentRepository;
  private final LabResultRepository labResultRepository;
  private final PatientRepository patientRepository;
  private final DoctorRepository doctorRepository;
  private final DocumentStorage documentStorage;
  private final ExtractionQueue extractionQueue;
  private final LabResultNormalizer labResultNormalizer;
  private final LabAlertService labAlertService;
  private final PatientAccessGuard patientAccessGuard;
  private final AuditService auditService;
  private final DocumentProperties properties;
  private final ObjectMapper objectMapper;
  private final TransactionTemplate transactionTemplate;

  @PersistenceContext
  private EntityManager entityManager;

  public DocumentService(
      DocumentRepository documentRepository,
      LabResultRepository labResultRepository,
      PatientRepository patientRepository,
      DoctorRepository doctorRepository,
      DocumentStorage documentStorage,
      ExtractionQueue extractionQueue,
      LabResultNormalizer labResultNormalizer,
      LabAlertService labAlertService,
      PatientAccessGuard patientAccessGuard,
      AuditService auditService,
      DocumentProperties properties,
      ObjectMapper objectMapper,
      PlatformTransactionManager transactionManager) {
    this.documentRepository = documentRepository;
    this.labResultRepository = labResultRepository;
    this.patientRepository = patientRepository;
    this.doctorRepository = doctorRepository;
    this.documentStorage = documentStorage;
    this.extractionQueue = extractionQueue;
    this.labResultNormalizer = labResultNormalizer;
    this.labAlertService = labAlertService;
    this.patientAccessGuard = patientAccessGuard;
    this.auditService = auditService;
    this.properties = properties;
    this.objectMapper = objectMapper;
    this.transactionTemplate = new TransactionTemplate(transactionManager);
  }

  @Transactional
  public DocumentDtos.UploadCreated createUpload(
      UUID patientUserId, DocumentDtos.CreateUploadRequest request) {
    Patient patient = findPatient(patientUserId);
    patientAccessGuard.requireProcessingConsent(patient);
    String filename = sanitizeFilename(request.filename());
    String contentType = normalizeContentType(request.contentType());
    String extension = validateUpload(filename, contentType, request.sizeBytes());
    validateDocumentDate(request.documentDate());
    // Cost/abuse quota (lows): extraction is per-upload model spend.
    if (documentRepository.countByPatientIdAndCreatedAtAfter(
        patient.getId(), java.time.Instant.now().minus(java.time.Duration.ofDays(1))) >= 50) {
      throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "upload_quota",
          "Limite diário de envios atingido. Tente novamente amanhã.");
    }

    String storageKey = "documents/" + UUID.randomUUID() + "/original." + extension;
    DocumentStorage.PresignedUpload upload =
        documentStorage.createUploadUrl(storageKey, contentType, request.sizeBytes());

    Document document = new Document();
    document.setPatient(patient);
    document.setTitle(titleOrDefault(request.title(), filename));
    document.setCategory(request.category());
    document.setDocumentDate(request.documentDate());
    document.setOriginalFilename(filename);
    document.setContentType(contentType);
    document.setSizeBytes(request.sizeBytes());
    document.setStorageKey(storageKey);
    document.setStatus(DocumentStatus.PENDING_UPLOAD);
    document.setUploadExpiresAt(upload.expiresAt());
    documentRepository.saveAndFlush(document);

    audit(AtorTipo.PACIENTE, patientUserId, "document.upload_created", document,
        Map.of("category", categoryName(document), "sizeBytes", document.getSizeBytes()));
    return new DocumentDtos.UploadCreated(
        DocumentDtos.DocumentSummary.of(document),
        upload.url(),
        upload.expiresAt(),
        upload.requiredHeaders());
  }

  @Transactional
  public DocumentDtos.UploadUrl refreshUploadUrl(UUID patientUserId, UUID documentId) {
    Patient patient = findPatient(patientUserId);
    patientAccessGuard.requireProcessingConsent(patient);
    Document document = findPatientDocument(patient, documentId);
    if (document.getStatus() != DocumentStatus.PENDING_UPLOAD) {
      throw conflict("upload_not_pending", "Este documento não está aguardando upload.");
    }
    DocumentStorage.PresignedUpload upload = documentStorage.createUploadUrl(
        document.getStorageKey(), document.getContentType(), document.getSizeBytes());
    int refreshed = documentRepository.refreshPendingUploadExpiry(
        document.getId(), upload.expiresAt(), Instant.now().minus(CLEANUP_LEASE),
        DocumentStatus.PENDING_UPLOAD);
    if (refreshed == 0) {
      Document current = findPatientDocument(patient, documentId);
      if (current.getStatus() == DocumentStatus.UPLOAD_EXPIRED
          || current.getEnqueueClaimToken() != null) {
        throw new ApiException(HttpStatus.GONE, "upload_expired",
            "O prazo para enviar este arquivo expirou. Inicie um novo upload.");
      }
      throw conflict("upload_not_pending", "Este documento não está aguardando upload.");
    }
    Document refreshedDocument = findPatientDocument(patient, documentId);
    audit(AtorTipo.PACIENTE, patientUserId, "document.upload_url_issued",
        refreshedDocument, Map.of());
    return new DocumentDtos.UploadUrl(
        document.getId(), upload.url(), upload.expiresAt(), upload.requiredHeaders());
  }

  /**
   * Verifies the uploaded object and enqueues extraction. Safe to retry: a
   * document that already reached the queue returns without another message;
   * a received document whose enqueue failed can be completed again.
   */
  public DocumentDtos.DocumentSummary completeUpload(UUID patientUserId, UUID documentId) {
    Patient patient = findPatient(patientUserId);
    Document document = findPatientDocument(patient, documentId);

    if (document.getQueuedAt() != null
        || Set.of(DocumentStatus.QUEUED, DocumentStatus.PROCESSING,
            DocumentStatus.EXTRACTED, DocumentStatus.CONFIRMED, DocumentStatus.FAILED)
            .contains(document.getStatus())) {
      return DocumentDtos.DocumentSummary.of(document);
    }
    if (document.getStatus() == DocumentStatus.UPLOAD_EXPIRED) {
      throw new ApiException(HttpStatus.GONE, "upload_expired",
          "O prazo para enviar este arquivo expirou. Inicie um novo upload.");
    }
    patientAccessGuard.requireProcessingConsent(patient);
    if (document.getStatus() == DocumentStatus.PENDING_UPLOAD) {
      verifyUploadedObject(patientUserId, document);
      document = findPatientDocument(patient, documentId);
    }
    if (document.getStatus() != DocumentStatus.RECEIVED) {
      throw conflict("upload_not_completable", "Este upload não pode ser concluído agora.");
    }
    patientAccessGuard.requireProcessingConsent(patient);

    UUID claimToken = UUID.randomUUID();
    Instant now = Instant.now();
    int claimed = documentRepository.claimEnqueue(
        documentId, claimToken, now, now.minusSeconds(120), DocumentStatus.RECEIVED);
    if (claimed == 0) {
      Document current = findPatientDocument(patient, documentId);
      if (current.getQueuedAt() != null) {
        return DocumentDtos.DocumentSummary.of(current);
      }
      throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "enqueue_in_progress",
          "O documento já está sendo enfileirado. Tente novamente em instantes.");
    }

    try {
      extractionQueue.enqueue(documentId);
    } catch (RuntimeException e) {
      documentRepository.releaseEnqueueClaim(documentId, claimToken);
      if (e instanceof ApiException apiException) {
        throw apiException;
      }
      throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "enqueue_failed",
          "Não foi possível enfileirar o documento. Tente concluir o upload novamente.");
    }

    documentRepository.markQueued(
        documentId, claimToken, Instant.now(), DocumentStatus.QUEUED);
    Document queued = findPatientDocument(patient, documentId);
    transactionTemplate.executeWithoutResult(status ->
        audit(AtorTipo.PACIENTE, patientUserId, "document.extraction_queued", queued, Map.of()));
    return DocumentDtos.DocumentSummary.of(queued);
  }

  @Transactional(readOnly = true)
  public DocumentDtos.DocumentList listPatientDocuments(
      UUID patientUserId, String query, DocumentCategory category, DocumentStatus status,
      LocalDate fromDate, LocalDate toDate, int page, int size) {
    Patient patient = findPatient(patientUserId);
    return search(patient.getId(), query, category, status, fromDate, toDate, page, size);
  }

  @Transactional
  public DocumentDtos.PatientDocument getPatientDocument(UUID patientUserId, UUID documentId) {
    Patient patient = findPatient(patientUserId);
    Document document = findPatientDocument(patient, documentId);
    audit(AtorTipo.PACIENTE, patientUserId, "document.read", document, Map.of());
    return patientDocument(document);
  }

  @Transactional
  public DocumentDtos.DownloadUrl patientDownloadUrl(UUID patientUserId, UUID documentId) {
    Patient patient = findPatient(patientUserId);
    Document document = findPatientDocument(patient, documentId);
    return downloadUrl(AtorTipo.PACIENTE, patientUserId, document);
  }

  @Transactional
  public DocumentDtos.PatientDocument updatePatientDocument(
      UUID patientUserId, UUID documentId, DocumentDtos.UpdateDocumentRequest request) {
    Patient patient = findPatient(patientUserId);
    Document document = findPatientDocument(patient, documentId);
    List<String> changed = applyMetadata(
        document, request.title(), request.category(), request.documentDate());
    documentRepository.save(document);
    audit(AtorTipo.PACIENTE, patientUserId, "document.updated", document,
        Map.of("changedFields", changed));
    return patientDocument(document);
  }

  @Transactional
  public DocumentDtos.PatientDocument confirmExtraction(
      UUID patientUserId, UUID documentId, DocumentDtos.ConfirmExtractionRequest request) {
    Patient patient = findPatient(patientUserId);
    patientAccessGuard.requireProcessingConsent(patient);
    Document document = findPatientDocument(patient, documentId);
    requireExtracted(document);

    List<LabResultNormalizer.NormalizedLabResult> normalizedLabs = request.labResults() == null
        ? null
        : normalizeLabs(request.labResults(),
            request.documentDate() != null ? request.documentDate() : document.getDocumentDate());
    boolean clinicalDataChanged = objectiveDataChanged(document, request.objectiveData())
        || labResultsChanged(document, normalizedLabs);
    List<String> changed = applyMetadata(
        document, request.title(), request.category(), request.documentDate());
    if (request.objectiveData() != null) {
      document.setObjectiveData(validatedJson(request.objectiveData(), true));
      changed.add("objectiveData");
    }
    if (normalizedLabs != null) {
      replaceLabResults(document, normalizedLabs);
      changed.add("labResults");
    }
    if (clinicalDataChanged || changed.contains("category") || changed.contains("documentDate")) {
      document.setDoctorValidatedAt(null);
      document.setDoctorValidatedBy(null);
    }
    document.setPatientConfirmedAt(Instant.now());
    document.setStatus(DocumentStatus.CONFIRMED);
    documentRepository.save(document);
    labAlertService.reconcileDocument(document, AtorTipo.PACIENTE, patientUserId,
        request.labResults() != null);
    audit(AtorTipo.PACIENTE, patientUserId, "document.extraction_confirmed", document,
        Map.of("changedFields", changed, "clinicalDataChanged", clinicalDataChanged));
    return patientDocument(document);
  }

  @Transactional
  public DocumentDtos.DoctorDocumentList listDoctorDocuments(
      UUID doctorUserId, UUID patientId, String query, DocumentCategory category,
      DocumentStatus status, LocalDate fromDate, LocalDate toDate, int page, int size) {
    Doctor doctor = findDoctor(doctorUserId);
    Patient patient = patientRepository.findById(patientId)
        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "patient_not_found",
            "Paciente não encontrado."));
    requireLinkedDoctor(doctor, patient);
    validateSearch(page, size, fromDate, toDate);
    Sort sort = Sort.by(
        Sort.Order.desc("documentDate").nullsLast(),
        Sort.Order.desc("createdAt"),
        Sort.Order.asc("id"));
    Page<Document> result = documentRepository.searchByPatientId(
        patientId, escapeLike(query),
        category == null ? null : category.name(),
        status == null ? null : status.name(),
        fromDate, toDate,
        PageRequest.of(page, size, sort));
    DocumentDtos.DoctorDocumentList list = new DocumentDtos.DoctorDocumentList(
        result.getContent().stream()
            .map(document -> DocumentDtos.DoctorDocumentSummary.of(
                document, labAlertService.activeCountForDocument(document.getId())))
            .toList(),
        result.getTotalElements(), page, size);
    auditService.registrar(AtorTipo.MEDICO, doctorUserId, "document.list_read", "document",
        null, patient, Map.of("returned", list.documents().size()),
        br.com.oncotimeline.domain.AuditResultado.OK);
    return list;
  }

  @Transactional
  public DocumentDtos.DoctorDocument getDoctorDocument(UUID doctorUserId, UUID documentId) {
    Doctor doctor = findDoctor(doctorUserId);
    Document document = findDoctorDocument(doctor, documentId);
    audit(AtorTipo.MEDICO, doctorUserId, "document.read", document, Map.of());
    return doctorDocument(document);
  }

  @Transactional
  public DocumentDtos.DownloadUrl doctorDownloadUrl(UUID doctorUserId, UUID documentId) {
    Doctor doctor = findDoctor(doctorUserId);
    Document document = findDoctorDocument(doctor, documentId);
    return downloadUrl(AtorTipo.MEDICO, doctorUserId, document);
  }

  @Transactional
  public DocumentDtos.DoctorDocument validateDoctorDocument(
      UUID doctorUserId, UUID documentId, DocumentDtos.DoctorValidationRequest request) {
    Doctor doctor = findDoctor(doctorUserId);
    Document document = findDoctorDocument(doctor, documentId);
    requireExtracted(document);

    List<LabResultNormalizer.NormalizedLabResult> normalizedLabs = request.labResults() == null
        ? null
        : normalizeLabs(request.labResults(),
            request.documentDate() != null ? request.documentDate() : document.getDocumentDate());
    boolean clinicalDataChanged = objectiveDataChanged(document, request.objectiveData())
        || labResultsChanged(document, normalizedLabs);
    List<String> changed = applyMetadata(
        document, request.title(), request.category(), request.documentDate());
    if (request.objectiveData() != null) {
      document.setObjectiveData(validatedJson(request.objectiveData(), true));
      changed.add("objectiveData");
    }
    if (request.doctorOnlyData() != null) {
      document.setDoctorOnlyData(validatedJson(request.doctorOnlyData(), false));
      changed.add("doctorOnlyData");
    }
    if (normalizedLabs != null) {
      replaceLabResults(document, normalizedLabs);
      changed.add("labResults");
    }
    applyReviewFlags(document, request.relevant(), request.includeInReport(), changed);
    document.setDoctorValidatedAt(Instant.now());
    document.setDoctorValidatedBy(doctor);
    documentRepository.save(document);
    labAlertService.reconcileDocument(document, AtorTipo.MEDICO, doctorUserId,
        request.labResults() != null);
    audit(AtorTipo.MEDICO, doctorUserId, "document.doctor_validated", document,
        Map.of("changedFields", changed, "clinicalDataChanged", clinicalDataChanged));
    return doctorDocument(document);
  }

  @Transactional
  public DocumentDtos.DoctorDocument updateDoctorReviewFlags(
      UUID doctorUserId, UUID documentId, DocumentDtos.DoctorReviewFlagsRequest request) {
    Doctor doctor = findDoctor(doctorUserId);
    Document document = findDoctorDocument(doctor, documentId);
    if (document.getUploadedAt() == null
        || document.getStatus() == DocumentStatus.PENDING_UPLOAD
        || document.getStatus() == DocumentStatus.UPLOAD_EXPIRED) {
      throw conflict("upload_not_complete", "Este documento ainda não foi enviado.");
    }
    List<String> changed = new ArrayList<>();
    applyReviewFlags(document, request.relevant(), request.includeInReport(), changed);
    documentRepository.save(document);
    audit(AtorTipo.MEDICO, doctorUserId, "document.review_flags_updated", document,
        Map.of("changedFields", changed));
    return doctorDocument(document);
  }

  private void applyReviewFlags(
      Document document, Boolean relevant, Boolean includeInReport, List<String> changed) {
    if (relevant != null && document.isDoctorRelevant() != relevant) {
      document.setDoctorRelevant(relevant);
      changed.add("relevant");
    }
    if (includeInReport != null && document.isIncludeInReport() != includeInReport) {
      document.setIncludeInReport(includeInReport);
      changed.add("includeInReport");
    }
  }

  private void verifyUploadedObject(UUID patientUserId, Document document) {
    DocumentStorage.StoredObject stored = documentStorage.head(document.getStorageKey())
        .orElse(null);
    if (stored == null) {
      Instant now = Instant.now();
      if (document.getUploadExpiresAt().isBefore(now)) {
        documentRepository.expirePendingUploadIfUnclaimed(
            document.getId(), now, now.minus(CLEANUP_LEASE),
            DocumentStatus.PENDING_UPLOAD, DocumentStatus.UPLOAD_EXPIRED);
        throw new ApiException(HttpStatus.GONE, "upload_expired",
            "O prazo para enviar este arquivo expirou. Inicie um novo upload.");
      }
      throw conflict("upload_not_found",
          "O arquivo ainda não foi recebido. Envie o arquivo e tente novamente.");
    }
    if (stored.sizeBytes() != document.getSizeBytes()
        || !normalizeContentType(stored.contentType()).equals(document.getContentType())) {
      throw conflict("upload_mismatch",
          "O arquivo recebido não corresponde ao upload informado.");
    }
    Instant now = Instant.now();
    int received = documentRepository.markPendingUploadReceived(
        document.getId(), now, stored.etag(), stored.versionId(),
        now.minus(CLEANUP_LEASE),
        DocumentStatus.PENDING_UPLOAD, DocumentStatus.RECEIVED);
    if (received == 0) {
      Document current = documentRepository.findById(document.getId()).orElseThrow();
      if (current.getStatus() == DocumentStatus.PENDING_UPLOAD
          || current.getStatus() == DocumentStatus.UPLOAD_EXPIRED) {
        throw new ApiException(HttpStatus.GONE, "upload_expired",
            "O prazo para enviar este arquivo expirou. Inicie um novo upload.");
      }
      return;
    }
    transactionTemplate.executeWithoutResult(status -> {
      Document receivedDocument = documentRepository.findById(document.getId()).orElseThrow();
      audit(AtorTipo.PACIENTE, patientUserId, "document.upload_completed", receivedDocument,
          Map.of("sizeBytes", receivedDocument.getSizeBytes()));
    });
  }

  private void validateSearch(int page, int size, LocalDate fromDate, LocalDate toDate) {
    if (page < 0 || page > 1000 || size < 1 || size > 100) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_pagination",
          "Informe uma paginação válida.");
    }
    if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_date_range",
          "O período informado é inválido.");
    }
  }

  private DocumentDtos.DocumentList search(
      UUID patientId, String query, DocumentCategory category, DocumentStatus status,
      LocalDate fromDate, LocalDate toDate, int page, int size) {
    validateSearch(page, size, fromDate, toDate);
    Sort sort = Sort.by(
        Sort.Order.desc("documentDate").nullsLast(),
        Sort.Order.desc("createdAt"),
        Sort.Order.asc("id"));
    Page<Document> result = documentRepository.searchByPatientId(
        patientId, escapeLike(query),
        category == null ? null : category.name(),
        status == null ? null : status.name(),
        fromDate, toDate,
        PageRequest.of(page, size, sort));
    return new DocumentDtos.DocumentList(
        result.getContent().stream().map(DocumentDtos.DocumentSummary::of).toList(),
        result.getTotalElements(), page, size);
  }

  private DocumentDtos.DownloadUrl downloadUrl(
      AtorTipo actorType, UUID actorUserId, Document document) {
    if (document.getUploadedAt() == null
        || document.getStatus() == DocumentStatus.PENDING_UPLOAD
        || document.getStatus() == DocumentStatus.UPLOAD_EXPIRED) {
      throw conflict("upload_not_complete", "Este documento ainda não foi enviado.");
    }
    if (actorType == AtorTipo.MEDICO) {
      // M13 TOCTOU: re-read the patient row immediately before presigning,
      // so a revoke/discharge/deletion committed since the initial guard
      // check blocks issuance. Residual: an already-issued URL stays valid
      // until its short TTL (<=5 min, default 2) — S3 presigns cannot be
      // revoked individually.
      entityManager.refresh(document.getPatient());
      patientAccessGuard.requireDoctorAccess(document.getPatient());
    }
    DocumentStorage.PresignedDownload download = documentStorage.createDownloadUrl(
        document.getStorageKey(), document.getStorageVersionId(),
        document.getOriginalFilename(), document.getContentType());
    audit(actorType, actorUserId, "document.download_url_issued", document, Map.of());
    return new DocumentDtos.DownloadUrl(download.url(), download.expiresAt());
  }

  private List<String> applyMetadata(
      Document document, String title, DocumentCategory category, LocalDate documentDate) {
    validateDocumentDate(documentDate);
    List<String> changed = new ArrayList<>();
    if (title != null) {
      String cleanTitle = title.trim();
      if (cleanTitle.isBlank()) {
        throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_title",
            "Informe um título válido.");
      }
      if (!cleanTitle.equals(document.getTitle())) {
        document.setTitle(cleanTitle);
        changed.add("title");
      }
    }
    if (category != null && category != document.getCategory()) {
      document.setCategory(category);
      changed.add("category");
    }
    if (documentDate != null && !documentDate.equals(document.getDocumentDate())) {
      document.setDocumentDate(documentDate);
      changed.add("documentDate");
    }
    return changed;
  }

  private List<LabResultNormalizer.NormalizedLabResult> normalizeLabs(
      List<DocumentDtos.LabResultInput> inputs, LocalDate documentDate) {
    try {
      return labResultNormalizer.normalizeAll(
          inputs.stream().map(DocumentDtos.LabResultInput::toCore).toList(), documentDate);
    } catch (InvalidLabResultException e) {
      throw new ApiException(
          HttpStatus.UNPROCESSABLE_ENTITY, "invalid_lab_result", e.getMessage());
    }
  }

  private void replaceLabResults(
      Document document, List<LabResultNormalizer.NormalizedLabResult> normalizedLabs) {
    List<LabResult> existing = labResultRepository.findByDocumentIdOrderByParameterNameAsc(
        document.getId());
    labResultRepository.deleteAll(existing);
    labResultRepository.flush();
    List<LabResult> replacements = normalizedLabs.stream().map(normalized -> {
      LabResult result = new LabResult();
      result.setDocument(document);
      result.setPatient(document.getPatient());
      result.setParameterCode(normalized.parameterCode());
      result.setParameterName(normalized.parameterName());
      result.setValueNumeric(normalized.valueNumeric());
      result.setValueText(normalized.valueText());
      result.setComparator(normalized.comparator());
      result.setUnit(normalized.unit());
      result.setOriginalValue(normalized.originalValue());
      result.setOriginalUnit(normalized.originalUnit());
      result.setReferenceLow(normalized.referenceLow());
      result.setReferenceHigh(normalized.referenceHigh());
      result.setReferenceText(normalized.referenceText());
      result.setResultDate(normalized.resultDate());
      return result;
    }).toList();
    labResultRepository.saveAllAndFlush(replacements);
  }

  private boolean objectiveDataChanged(Document document, Map<String, Object> objectiveData) {
    return objectiveData != null && !objectiveData.equals(parseJson(document.getObjectiveData()));
  }

  private boolean labResultsChanged(
      Document document, List<LabResultNormalizer.NormalizedLabResult> normalizedLabs) {
    if (normalizedLabs == null) {
      return false;
    }
    List<String> existing = labResultRepository
        .findByDocumentIdOrderByParameterNameAsc(document.getId()).stream()
        .map(result -> String.join("|",
            String.valueOf(result.getParameterCode()),
            String.valueOf(result.getValueNumeric()),
            String.valueOf(result.getComparator()),
            String.valueOf(result.getUnit())))
        .sorted()
        .toList();
    List<String> replacement = normalizedLabs.stream()
        .map(result -> String.join("|",
            String.valueOf(result.parameterCode()),
            String.valueOf(result.valueNumeric()),
            String.valueOf(result.comparator()),
            String.valueOf(result.unit())))
        .sorted()
        .toList();
    return !existing.equals(replacement);
  }

  private String validatedJson(Map<String, Object> node, boolean objectiveData) {
    if (node == null) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_extracted_data",
          "Os dados extraídos devem ser um objeto.");
    }
    if (objectiveData) {
      rejectDoctorOnlyKeys(node);
    }
    try {
      String json = objectMapper.writeValueAsString(node);
      if (json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
          > MAX_OBJECTIVE_DATA_BYTES) {
        throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "extracted_data_too_large",
            "Os dados extraídos são grandes demais.");
      }
      return json;
    } catch (JsonProcessingException e) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_extracted_data",
          "Os dados extraídos são inválidos.");
    }
  }

  private void rejectDoctorOnlyKeys(Object node) {
    if (node instanceof Map<?, ?> map) {
      for (Map.Entry<?, ?> field : map.entrySet()) {
        String key = String.valueOf(field.getKey());
        // Free-form fields carry the label in "name"; a synonym label such as
        // "Impressão diagnóstica" is doctor-only even though the key is benign.
        boolean doctorOnlyFieldName = "name".equals(key)
            && field.getValue() instanceof String label
            && ObjectiveFieldPolicy.isDoctorOnlyName(label);
        if (ObjectiveFieldPolicy.isDoctorOnlyName(key) || doctorOnlyFieldName) {
          throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "doctor_only_data_not_allowed",
              "Dados de interpretação devem ficar separados dos dados objetivos.");
        }
        rejectDoctorOnlyKeys(field.getValue());
      }
    } else if (node instanceof List<?> list) {
      list.forEach(this::rejectDoctorOnlyKeys);
    }
  }

  private DocumentDtos.PatientDocument patientDocument(Document document) {
    return new DocumentDtos.PatientDocument(
        document.getId(),
        document.getPatient().getId(),
        document.getTitle(),
        document.getCategory(),
        document.getDocumentDate(),
        document.getStatus(),
        document.getOriginalFilename(),
        document.getContentType(),
        document.getSizeBytes(),
        sanitizeObjectiveForPatient(parseJson(document.getObjectiveData())),
        labViews(document),
        document.getExtractionLegibility(),
        document.getPatientConfirmedAt(),
        document.getCreatedAt(),
        document.getUpdatedAt());
  }

  /** Defense in depth for rows stored before the synonym policy existed. */
  private Map<String, Object> sanitizeObjectiveForPatient(Map<String, Object> input) {
    Map<String, Object> output = new java.util.LinkedHashMap<>();
    input.forEach((key, value) -> {
      if (!ObjectiveFieldPolicy.isDoctorOnlyName(key)) {
        output.put(key, sanitizeObjectiveValue(value));
      }
    });
    return output;
  }

  private Object sanitizeObjectiveValue(Object value) {
    if (value instanceof Map<?, ?> map) {
      Map<String, Object> nested = new java.util.LinkedHashMap<>();
      map.forEach((key, nestedValue) -> {
        String stringKey = String.valueOf(key);
        if (!ObjectiveFieldPolicy.isDoctorOnlyName(stringKey)) {
          nested.put(stringKey, sanitizeObjectiveValue(nestedValue));
        }
      });
      return nested;
    }
    if (value instanceof List<?> list) {
      return list.stream()
          .filter(item -> !(item instanceof Map<?, ?> map
              && map.get("name") instanceof String label
              && ObjectiveFieldPolicy.isDoctorOnlyName(label)))
          .map(this::sanitizeObjectiveValue)
          .toList();
    }
    return value;
  }

  private DocumentDtos.DoctorDocument doctorDocument(Document document) {
    return new DocumentDtos.DoctorDocument(
        document.getId(),
        document.getPatient().getId(),
        document.getPatient().getNome(),
        document.getTitle(),
        document.getCategory(),
        document.getDocumentDate(),
        document.getStatus(),
        document.getOriginalFilename(),
        document.getContentType(),
        document.getSizeBytes(),
        parseJson(document.getObjectiveData()),
        parseJson(document.getDoctorOnlyData()),
        labViews(document),
        document.getExtractionError(),
        document.getUploadedAt(),
        document.getQueuedAt(),
        document.getExtractedAt(),
        document.getPatientConfirmedAt(),
        document.getDoctorValidatedAt(),
        document.getDoctorValidatedBy() == null ? null : document.getDoctorValidatedBy().getId(),
        document.isDoctorRelevant(),
        document.isIncludeInReport(),
        labAlertService.documentAlerts(document.getId()),
        document.getExtractionLegibility(),
        document.getCreatedAt(),
        document.getUpdatedAt());
  }

  private List<DocumentDtos.LabResultView> labViews(Document document) {
    return labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId())
        .stream().map(DocumentDtos.LabResultView::of).toList();
  }

  private Map<String, Object> parseJson(String json) {
    try {
      return objectMapper.readValue(
          json == null || json.isBlank() ? "{}" : json,
          new TypeReference<Map<String, Object>>() { });
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Stored document JSON is invalid", e);
    }
  }

  private String validateUpload(String filename, String contentType, long sizeBytes) {
    long maxSize = Math.min(properties.maxSizeBytes(), DATABASE_MAX_SIZE_BYTES);
    if (sizeBytes <= 0 || sizeBytes > maxSize) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_file_size",
          "O arquivo deve ter no máximo 25 MB.");
    }
    int dot = filename.lastIndexOf('.');
    String extension = dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    String expectedContentType = CONTENT_TYPE_BY_EXTENSION.get(extension);
    if (expectedContentType == null || !expectedContentType.equals(contentType)) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "unsupported_file_type",
          "Envie um arquivo PDF ou uma imagem JPG, PNG ou WebP.");
    }
    return extension;
  }

  private String sanitizeFilename(String filename) {
    String clean = filename == null ? "" : filename.replace('\\', '/');
    clean = clean.substring(clean.lastIndexOf('/') + 1).trim();
    if (clean.isBlank() || clean.equals(".") || clean.equals("..")
        || clean.chars().anyMatch(Character::isISOControl)) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_filename",
          "Informe um nome de arquivo válido.");
    }
    return clean;
  }

  private String titleOrDefault(String title, String filename) {
    if (title != null && !title.isBlank()) {
      return title.trim();
    }
    int dot = filename.lastIndexOf('.');
    return dot > 0 ? filename.substring(0, dot) : filename;
  }

  private String normalizeContentType(String contentType) {
    if (contentType == null) {
      return "";
    }
    return contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
  }

  private void validateDocumentDate(LocalDate documentDate) {
    if (documentDate != null && documentDate.isAfter(LocalDate.now(BRAZIL_ZONE))) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_document_date",
          "A data do documento não pode estar no futuro.");
    }
  }

  private void requireExtracted(Document document) {
    if (document.getStatus() != DocumentStatus.EXTRACTED
        && document.getStatus() != DocumentStatus.CONFIRMED) {
      throw conflict("extraction_not_ready",
          "A extração deste documento ainda não está pronta para conferência.");
    }
  }

  private Patient findPatient(UUID patientUserId) {
    return patientRepository.findByUserId(patientUserId)
        .orElseThrow(() -> new IllegalStateException(
            "Patient user without profile: " + patientUserId));
  }

  private Doctor findDoctor(UUID doctorUserId) {
    return doctorRepository.findByUserId(doctorUserId)
        .orElseThrow(() -> new IllegalStateException(
            "Doctor user without profile: " + doctorUserId));
  }

  private Document findPatientDocument(Patient patient, UUID documentId) {
    Document document = documentRepository.findById(documentId)
        .orElseThrow(() -> documentNotFound());
    if (!document.getPatient().getId().equals(patient.getId())) {
      throw accessDenied();
    }
    return document;
  }

  private Document findDoctorDocument(Doctor doctor, UUID documentId) {
    Document document = documentRepository.findById(documentId)
        .orElseThrow(() -> documentNotFound());
    requireLinkedDoctor(doctor, document.getPatient());
    return document;
  }

  private void requireLinkedDoctor(Doctor doctor, Patient patient) {
    if (!patient.getDoctor().getId().equals(doctor.getId())) {
      throw accessDenied();
    }
    patientAccessGuard.requireDoctorAccess(patient);
  }

  private void audit(
      AtorTipo actorType, UUID actorUserId, String action, Document document,
      Map<String, Object> metadata) {
    auditService.registrar(actorType, actorUserId, action, "document",
        document.getId().toString(), document.getPatient(), metadata,
        br.com.oncotimeline.domain.AuditResultado.OK);
  }

  private String categoryName(Document document) {
    return document.getCategory() == null ? "unclassified" : document.getCategory().getLabel();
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

  private ApiException documentNotFound() {
    return new ApiException(HttpStatus.NOT_FOUND, "document_not_found",
        "Documento não encontrado.");
  }

  private ApiException accessDenied() {
    return new ApiException(HttpStatus.FORBIDDEN, "access_denied",
        "Você não tem acesso a este recurso.");
  }

  private ApiException conflict(String code, String message) {
    return new ApiException(HttpStatus.CONFLICT, code, message);
  }
}
