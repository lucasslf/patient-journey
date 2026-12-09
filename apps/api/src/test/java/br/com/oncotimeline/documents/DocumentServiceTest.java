package br.com.oncotimeline.documents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import br.com.oncotimeline.alerts.LabAlertService;
import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.privacy.PatientAccessGuard;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.User;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

@ExtendWith(MockitoExtension.class)
class DocumentServiceTest {

  @Mock
  private DocumentRepository documentRepository;
  @Mock
  private LabResultRepository labResultRepository;
  @Mock
  private PatientRepository patientRepository;
  @Mock
  private DoctorRepository doctorRepository;
  @Mock
  private DocumentStorage documentStorage;
  @Mock
  private ExtractionQueue extractionQueue;
  @Mock
  private LabAlertService labAlertService;
  @Mock
  private PatientAccessGuard patientAccessGuard;
  @Mock
  private AuditService auditService;
  @Mock
  private PlatformTransactionManager transactionManager;

  private DocumentService service;
  private Doctor doctor;
  private Patient patient;
  private Document document;

  @BeforeEach
  void setup() {
    lenient().when(patientAccessGuard.status(any()))
        .thenReturn(PatientAccessGuard.AccessStatus.ACTIVE);
    lenient().when(patientAccessGuard.isActive(any())).thenReturn(true);
    service = new DocumentService(
        documentRepository,
        labResultRepository,
        patientRepository,
        doctorRepository,
        documentStorage,
        extractionQueue,
        new LabResultNormalizer(),
        labAlertService,
        patientAccessGuard,
        auditService,
        new DocumentProperties("documents-bucket", "queue-url", "sa-east-1", "", 10, 5,
            26_214_400, 24),
        new ObjectMapper(),
        transactionManager);

    doctor = doctor();
    patient = patient(doctor);
    document = document(patient);
  }

  @Test
  void createUploadValidatesTypeAndReturnsPresignedPut() {
    stubPatient();
    when(documentStorage.createUploadUrl(anyString(), eq("application/pdf"), eq(1234L)))
        .thenReturn(new DocumentStorage.PresignedUpload(
            "https://storage.example/upload", Instant.now().plusSeconds(600),
            Map.of("Content-Type", "application/pdf", "Content-Length", "1234")));
    when(documentRepository.saveAndFlush(any(Document.class))).thenAnswer(invocation -> {
      Document saved = invocation.getArgument(0);
      saved.setId(UUID.randomUUID());
      saved.setCreatedAt(Instant.now());
      saved.setUpdatedAt(Instant.now());
      return saved;
    });

    var created = service.createUpload(patient.getUser().getId(),
        new DocumentDtos.CreateUploadRequest(
            "hemograma.pdf", "application/pdf", 1234, null,
            DocumentCategory.LABORATORY, LocalDate.of(2026, 4, 18)));

    assertEquals(DocumentStatus.PENDING_UPLOAD, created.document().status());
    assertEquals("hemograma", created.document().title());
    assertTrue(created.uploadUrl().startsWith("https://storage.example/"));
    verify(auditService).registrar(any(), eq(patient.getUser().getId()),
        eq("document.upload_created"), eq("document"), anyString(), eq(patient), any(), any());
  }

  @Test
  void createUploadRejectsExtensionContentTypeMismatchAndOversize() {
    stubPatient();

    ApiException mismatch = assertThrows(ApiException.class, () ->
        service.createUpload(patient.getUser().getId(),
            new DocumentDtos.CreateUploadRequest(
                "hemograma.pdf", "image/png", 1234, null, null, null)));
    ApiException oversize = assertThrows(ApiException.class, () ->
        service.createUpload(patient.getUser().getId(),
            new DocumentDtos.CreateUploadRequest(
                "hemograma.pdf", "application/pdf", 26_214_401, null, null, null)));

    // HEIC/HEIF: the extraction model cannot read them, so they are
    // rejected at upload instead of failing extraction later.
    ApiException heic = assertThrows(ApiException.class, () ->
        service.createUpload(patient.getUser().getId(),
            new DocumentDtos.CreateUploadRequest(
                "foto.heic", "image/heic", 1234, null, null, null)));

    assertEquals("unsupported_file_type", mismatch.getCodigo());
    assertEquals("invalid_file_size", oversize.getCodigo());
    assertEquals("unsupported_file_type", heic.getCodigo());
    verify(documentStorage, never()).createUploadUrl(anyString(), anyString(), anyLong());
  }

  @Test
  void completeUploadIsIdempotentAfterQueueing() {
    stubPatient();
    document.setStatus(DocumentStatus.QUEUED);
    document.setUploadedAt(Instant.now());
    document.setQueuedAt(Instant.now());
    stubDocument();

    var completed = service.completeUpload(patient.getUser().getId(), document.getId());

    assertEquals(DocumentStatus.QUEUED, completed.status());
    verify(extractionQueue, never()).enqueue(any());
    verify(documentStorage, never()).head(anyString());
  }

  @Test
  void completeUploadCanRetryAfterEnqueueFailure() {
    stubPatient();
    document.setStatus(DocumentStatus.RECEIVED);
    document.setUploadedAt(Instant.now());
    stubDocument();
    when(documentRepository.claimEnqueue(eq(document.getId()), any(), any(), any(),
        eq(DocumentStatus.RECEIVED))).thenReturn(1);
    doThrow(new IllegalStateException("SQS unavailable"))
        .when(extractionQueue).enqueue(document.getId());

    ApiException error = assertThrows(ApiException.class,
        () -> service.completeUpload(patient.getUser().getId(), document.getId()));

    assertEquals("enqueue_failed", error.getCodigo());
    verify(documentRepository).releaseEnqueueClaim(eq(document.getId()), any());

    // Retry succeeds without needing the object to be uploaded again.
    org.mockito.Mockito.reset(extractionQueue);
    when(documentRepository.markQueued(eq(document.getId()), any(), any(),
        eq(DocumentStatus.QUEUED))).thenReturn(1);
    var completed = service.completeUpload(patient.getUser().getId(), document.getId());
    assertNotNull(completed);
    verify(extractionQueue).enqueue(document.getId());
  }

  @Test
  void completeUploadRejectsStoredObjectMismatch() {
    stubPatient();
    stubDocument();
    when(documentStorage.head(document.getStorageKey()))
        .thenReturn(Optional.of(new DocumentStorage.StoredObject(
            999, "application/pdf", "etag", "version-1")));

    ApiException error = assertThrows(ApiException.class,
        () -> service.completeUpload(patient.getUser().getId(), document.getId()));

    assertEquals("upload_mismatch", error.getCodigo());
    verify(extractionQueue, never()).enqueue(any());
  }

  @Test
  void refreshUploadUrlLosesToCleanupClaim() {
    stubPatient();
    stubDocument();
    when(documentStorage.createUploadUrl(
        document.getStorageKey(), document.getContentType(), document.getSizeBytes()))
        .thenReturn(new DocumentStorage.PresignedUpload(
            "https://storage.example/upload", Instant.now().plusSeconds(600), Map.of()));
    when(documentRepository.refreshPendingUploadExpiry(
        eq(document.getId()), any(), any(), eq(DocumentStatus.PENDING_UPLOAD)))
        .thenReturn(0);
    document.setEnqueueClaimToken(UUID.randomUUID());
    document.setEnqueueClaimedAt(Instant.now());

    ApiException error = assertThrows(ApiException.class,
        () -> service.refreshUploadUrl(patient.getUser().getId(), document.getId()));

    assertEquals("upload_expired", error.getCodigo());
  }

  @Test
  void completeUploadLosesToCleanupClaimWithoutEnqueueing() {
    stubPatient();
    stubDocument();
    when(documentStorage.head(document.getStorageKey()))
        .thenReturn(Optional.of(new DocumentStorage.StoredObject(
            document.getSizeBytes(), document.getContentType(), "etag", "version-1")));
    when(documentRepository.markPendingUploadReceived(
        eq(document.getId()), any(), eq("etag"), eq("version-1"), any(),
        eq(DocumentStatus.PENDING_UPLOAD), eq(DocumentStatus.RECEIVED)))
        .thenReturn(0);

    ApiException error = assertThrows(ApiException.class,
        () -> service.completeUpload(patient.getUser().getId(), document.getId()));

    assertEquals("upload_expired", error.getCodigo());
    verify(extractionQueue, never()).enqueue(any());
  }

  @Test
  void patientCannotReadAnotherPatientsDocument() {
    Patient otherPatient = patient(doctor);
    document.setPatient(otherPatient);
    stubPatient();
    stubDocument();

    ApiException error = assertThrows(ApiException.class,
        () -> service.getPatientDocument(patient.getUser().getId(), document.getId()));

    assertEquals(403, error.getStatus().value());
    assertEquals("access_denied", error.getCodigo());
  }

  @Test
  void unlinkedDoctorCannotReadOrDownloadDocument() {
    Doctor otherDoctor = doctor();
    when(doctorRepository.findByUserId(otherDoctor.getUser().getId()))
        .thenReturn(Optional.of(otherDoctor));
    stubDocument();

    ApiException readError = assertThrows(ApiException.class,
        () -> service.getDoctorDocument(otherDoctor.getUser().getId(), document.getId()));
    ApiException downloadError = assertThrows(ApiException.class,
        () -> service.doctorDownloadUrl(otherDoctor.getUser().getId(), document.getId()));

    assertEquals(403, readError.getStatus().value());
    assertEquals(403, downloadError.getStatus().value());
    verify(documentStorage, never())
        .createDownloadUrl(anyString(), any(), anyString(), anyString());
  }

  @Test
  void patientDocumentViewHasNoDoctorOnlyFields() {
    stubPatient();
    stubDocument();
    document.setObjectiveData("{\"examName\":\"Hemograma\"}");
    document.setDoctorOnlyData("{\"conclusion\":\"secret\"}");
    document.setExtractionError("internal detail");
    when(labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId()))
        .thenReturn(List.of());

    var view = service.getPatientDocument(patient.getUser().getId(), document.getId());

    assertEquals("Hemograma", view.objectiveData().get("examName"));
    List<String> components = Arrays.stream(
            DocumentDtos.PatientDocument.class.getRecordComponents())
        .map(component -> component.getName())
        .toList();
    assertFalse(components.contains("doctorOnlyData"));
    assertFalse(components.contains("extractionError"));
    assertFalse(components.contains("doctorValidatedAt"));
    assertFalse(components.contains("relevant"));
    assertFalse(components.contains("includeInReport"));
    assertFalse(view.toString().contains("secret"));
  }

  @Test
  void patientConfirmationNormalizesLabResultsAndClearsDoctorValidation() {
    stubPatient();
    stubDocument();
    document.setStatus(DocumentStatus.EXTRACTED);
    document.setUploadedAt(Instant.now());
    document.setQueuedAt(Instant.now());
    document.setExtractedAt(Instant.now());
    document.setDoctorValidatedAt(Instant.now());
    document.setDoctorValidatedBy(doctor);
    when(labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId()))
        .thenReturn(List.of());

    var confirmed = service.confirmExtraction(
        patient.getUser().getId(),
        document.getId(),
        new DocumentDtos.ConfirmExtractionRequest(
            null, null, null, Map.of("examName", "Hemograma"),
            List.of(
                labInput("Segmentados", "850", "/mm3"),
                labInput("Hemoglobina", "6,8", "g/dL"),
                labInput("Plaquetas", "19.500", "/mm3"))));

    assertEquals(DocumentStatus.CONFIRMED, confirmed.status());
    assertNotNull(confirmed.patientConfirmedAt());
    assertNull(document.getDoctorValidatedAt());
    assertNull(document.getDoctorValidatedBy());

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<LabResult>> captor = ArgumentCaptor.forClass(List.class);
    verify(labResultRepository).saveAllAndFlush(captor.capture());
    List<LabResult> saved = captor.getValue();
    assertEquals("neutrophils", saved.get(0).getParameterCode());
    assertEquals(new BigDecimal("850"), saved.get(0).getValueNumeric());
    assertEquals("hemoglobin", saved.get(1).getParameterCode());
    assertEquals(new BigDecimal("6.8"), saved.get(1).getValueNumeric());
    assertEquals("platelets", saved.get(2).getParameterCode());
    verify(labAlertService).reconcileDocument(
        eq(document), eq(br.com.oncotimeline.domain.AtorTipo.PACIENTE),
        eq(patient.getUser().getId()), eq(true));
    assertEquals(new BigDecimal("19500"), saved.get(2).getValueNumeric());
  }

  @Test
  void doctorValidationStoresDoctorOnlyDataSeparately() {
    when(doctorRepository.findByUserId(doctor.getUser().getId()))
        .thenReturn(Optional.of(doctor));
    stubDocument();
    document.setStatus(DocumentStatus.CONFIRMED);
    document.setUploadedAt(Instant.now());
    document.setQueuedAt(Instant.now());
    document.setExtractedAt(Instant.now());
    document.setPatientConfirmedAt(Instant.now());
    when(labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId()))
        .thenReturn(List.of());

    var validated = service.validateDoctorDocument(
        doctor.getUser().getId(),
        document.getId(),
        new DocumentDtos.DoctorValidationRequest(
            null, null, null,
            Map.of("examName", "Hemograma"),
            Map.of("conclusion", "Doctor-only conclusion"),
            null, true, true));

    assertEquals("Doctor-only conclusion", validated.doctorOnlyData().get("conclusion"));
    assertEquals(doctor.getId(), validated.doctorValidatedBy());
    assertNotNull(validated.doctorValidatedAt());
    assertTrue(validated.relevant());
    assertTrue(validated.includeInReport());
    verify(auditService).registrar(any(), eq(doctor.getUser().getId()),
        eq("document.doctor_validated"), eq("document"), anyString(), eq(patient), any(), any());
  }

  @Test
  void doctorReviewFlagsRequireLinkAndUploadedDocument() {
    when(doctorRepository.findByUserId(doctor.getUser().getId()))
        .thenReturn(Optional.of(doctor));
    stubDocument();
    document.setStatus(DocumentStatus.EXTRACTED);
    document.setUploadedAt(Instant.now());
    document.setQueuedAt(Instant.now());
    document.setExtractedAt(Instant.now());
    when(labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId()))
        .thenReturn(List.of());

    var updated = service.updateDoctorReviewFlags(
        doctor.getUser().getId(), document.getId(),
        new DocumentDtos.DoctorReviewFlagsRequest(true, false));

    assertTrue(updated.relevant());
    assertFalse(updated.includeInReport());
    verify(auditService).registrar(any(), eq(doctor.getUser().getId()),
        eq("document.review_flags_updated"), eq("document"), anyString(), eq(patient), any(),
        any());

    Doctor otherDoctor = doctor();
    when(doctorRepository.findByUserId(otherDoctor.getUser().getId()))
        .thenReturn(Optional.of(otherDoctor));
    ApiException error = assertThrows(ApiException.class, () ->
        service.updateDoctorReviewFlags(
            otherDoctor.getUser().getId(), document.getId(),
            new DocumentDtos.DoctorReviewFlagsRequest(false, true)));
    assertEquals(403, error.getStatus().value());
  }

  @Test
  void downloadUrlIssuanceIsAudited() {
    stubPatient();
    stubDocument();
    document.setStatus(DocumentStatus.QUEUED);
    document.setUploadedAt(Instant.now());
    document.setQueuedAt(Instant.now());
    when(documentStorage.createDownloadUrl(
        document.getStorageKey(), document.getStorageVersionId(),
        document.getOriginalFilename(), document.getContentType()))
        .thenReturn(new DocumentStorage.PresignedDownload(
            "https://storage.example/download", Instant.now().plusSeconds(300)));

    var download = service.patientDownloadUrl(patient.getUser().getId(), document.getId());

    assertTrue(download.url().startsWith("https://storage.example/"));
    verify(auditService).registrar(any(), eq(patient.getUser().getId()),
        eq("document.download_url_issued"), eq("document"), anyString(), eq(patient), any(),
        any());
  }

  private DocumentDtos.LabResultInput labInput(String name, String value, String unit) {
    return new DocumentDtos.LabResultInput(
        null, name, value, null, unit, null, null, null, null);
  }

  private void stubPatient() {
    when(patientRepository.findByUserId(patient.getUser().getId()))
        .thenReturn(Optional.of(patient));
  }

  private void stubDocument() {
    when(documentRepository.findById(document.getId())).thenReturn(Optional.of(document));
  }

  private Doctor doctor() {
    User user = new User();
    user.setId(UUID.randomUUID());
    Doctor result = new Doctor();
    result.setId(UUID.randomUUID());
    result.setUser(user);
    result.setNome("Dra. Teste");
    return result;
  }

  private Patient patient(Doctor linkedDoctor) {
    User user = new User();
    user.setId(UUID.randomUUID());
    Patient result = new Patient();
    result.setId(UUID.randomUUID());
    result.setUser(user);
    result.setDoctor(linkedDoctor);
    result.setNome("Maria Silva");
    return result;
  }

  private Document document(Patient owner) {
    Document result = new Document();
    result.setId(UUID.randomUUID());
    result.setPatient(owner);
    result.setTitle("Hemograma");
    result.setCategory(DocumentCategory.LABORATORY);
    result.setDocumentDate(LocalDate.of(2026, 4, 18));
    result.setOriginalFilename("hemograma.pdf");
    result.setContentType("application/pdf");
    result.setSizeBytes(1234);
    result.setStorageKey("documents/test/original.pdf");
    result.setStatus(DocumentStatus.PENDING_UPLOAD);
    result.setUploadExpiresAt(Instant.now().plusSeconds(600));
    result.setCreatedAt(Instant.now());
    result.setUpdatedAt(Instant.now());
    return result;
  }
}
