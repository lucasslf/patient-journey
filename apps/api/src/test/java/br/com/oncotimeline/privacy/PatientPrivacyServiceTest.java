package br.com.oncotimeline.privacy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.documents.Document;
import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.DocumentRepository;
import br.com.oncotimeline.documents.DocumentStatus;
import br.com.oncotimeline.documents.DocumentStorage;
import br.com.oncotimeline.documents.ExtractionQueue;
import br.com.oncotimeline.documents.LabResult;
import br.com.oncotimeline.documents.LabResultRepository;
import br.com.oncotimeline.domain.ConsentRecord;
import br.com.oncotimeline.domain.ConsentRecordRepository;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.PapelUsuario;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.RefreshTokenRepository;
import br.com.oncotimeline.domain.SexoPaciente;
import br.com.oncotimeline.domain.User;
import br.com.oncotimeline.domain.UserRepository;
import br.com.oncotimeline.termos.TermoConsentimentoService;
import br.com.oncotimeline.timeline.ManualEvent;
import br.com.oncotimeline.timeline.ManualEventRepository;
import br.com.oncotimeline.timeline.ManualEventType;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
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
import org.springframework.data.domain.PageImpl;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class PatientPrivacyServiceTest {

  @Mock private PatientRepository patientRepository;
  @Mock private UserRepository userRepository;
  @Mock private ConsentRecordRepository consentRecordRepository;
  @Mock private RefreshTokenRepository refreshTokenRepository;
  @Mock private DocumentRepository documentRepository;
  @Mock private LabResultRepository labResultRepository;
  @Mock private ManualEventRepository manualEventRepository;
  @Mock private DocumentStorage documentStorage;
  @Mock private ExtractionQueue extractionQueue;
  @Mock private TermoConsentimentoService termoService;
  @Mock private PasswordEncoder passwordEncoder;
  @Mock private br.com.oncotimeline.auth.AuthAttemptLimiter attemptLimiter;
  @Mock private AuditService auditService;

  private PatientPrivacyService service;
  private Patient patient;
  private ConsentRecord consent;

  @BeforeEach
  void setup() {
    ObjectMapper objectMapper = new ObjectMapper();
    objectMapper.findAndRegisterModules();
    service = new PatientPrivacyService(
        patientRepository, userRepository, consentRecordRepository,
        refreshTokenRepository, documentRepository, labResultRepository,
        manualEventRepository, documentStorage, extractionQueue, termoService,
        passwordEncoder, attemptLimiter, auditService, objectMapper, "");
    patient = patient();
    consent = consent(patient);
    lenient().when(attemptLimiter.reserve(org.mockito.ArgumentMatchers.anyList()))
        .thenReturn(new br.com.oncotimeline.auth.AuthAttemptLimiter.Reservation(java.util.List.of()));
    lenient().when(patientRepository.findByUserId(patient.getUser().getId()))
        .thenReturn(Optional.of(patient));
    // M1/M11: privacy mutations lock the patient row; deletion also locks
    // the user (session) row.
    lenient().when(patientRepository.findByUserIdForUpdate(patient.getUser().getId()))
        .thenReturn(Optional.of(patient));
    lenient().when(userRepository.findByIdForUpdate(patient.getUser().getId()))
        .thenReturn(Optional.of(patient.getUser()));
    org.springframework.test.util.ReflectionTestUtils.setField(
        service, "entityManager", org.mockito.Mockito.mock(EntityManager.class));
  }

  @Test
  void exportIsPatientBlindAndAuditsCountsOnly() throws Exception {
    Document document = document();
    document.setObjectiveData("""
        {"examName":"Hemograma","interpretation":"SECRET_INTERPRETATION",
         "nested":{"conclusion":"SECRET_CONCLUSION","field":"objective"},
         "fields":[{"name":"Segmentados","value":"850"},
                   {"name":"Impressão diagnóstica","value":"SECRET_SYNONYM"}]}
        """);
    document.setDoctorOnlyData("{\"conclusion\":\"SECRET_DOCTOR_ONLY\"}");
    document.setDoctorRelevant(true);
    document.setIncludeInReport(true);
    LabResult lab = lab(document);
    ManualEvent event = event();
    event.setDoctorComplement("VISIBLE_COMPLEMENT");
    when(documentRepository.countByPatientId(patient.getId())).thenReturn(1L);
    when(manualEventRepository.countByPatientId(patient.getId())).thenReturn(1L);
    when(labResultRepository.countByPatientId(patient.getId())).thenReturn(1L);
    when(documentRepository.findByPatientIdOrderByCreatedAtAscIdAsc(eq(patient.getId()), any()))
        .thenReturn(List.of(document));
    when(manualEventRepository
        .findByPatientIdOrderByEventDateAscCreatedAtAscIdAsc(eq(patient.getId()), any()))
        .thenReturn(new PageImpl<>(List.of(event)));
    when(labResultRepository.findByDocumentIdIn(List.of(document.getId())))
        .thenReturn(List.of(lab));
    when(consentRecordRepository.findByPatientIdOrderByConcedidoEmAscIdAsc(patient.getId()))
        .thenReturn(List.of(consent));
    when(documentStorage.createDownloadUrl(
        document.getStorageKey(), document.getStorageVersionId(),
        document.getOriginalFilename(), document.getContentType()))
        .thenReturn(new DocumentStorage.PresignedDownload(
            "https://storage.example/download", Instant.now().plusSeconds(600)));

    var export = service.exportData(patient.getUser().getId());
    String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(export);

    assertTrue(json.contains("Hemograma"));
    assertTrue(json.contains("Segmentados"));
    assertTrue(json.contains("https://storage.example/download"));
    assertFalse(json.contains("SECRET_INTERPRETATION"));
    assertFalse(json.contains("SECRET_SYNONYM"));
    assertFalse(json.contains("SECRET_CONCLUSION"));
    assertFalse(json.contains("SECRET_DOCTOR_ONLY"));
    assertTrue(json.contains("VISIBLE_COMPLEMENT")); // patient-visible (M15)
    assertTrue(export.manifest().complete());
    assertFalse(json.contains("SECRET_VALIDATED"));
    assertFalse(json.contains("SECRET_TREATMENT"));
    assertFalse(json.contains("doctorRelevant"));
    assertFalse(json.contains("includeInReport"));
    assertFalse(json.contains("storageKey"));
    assertFalse(json.contains("senhaHash"));

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> metadata = ArgumentCaptor.forClass(Map.class);
    verify(auditService).registrar(any(), eq(patient.getUser().getId()),
        eq("privacy.data_exported"), eq("patient_data_export"), eq(null), eq(patient),
        metadata.capture(), any());
    assertEquals(1, metadata.getValue().get("documentCount"));
    assertFalse(metadata.getValue().toString().contains("Hemograma"));
  }

  @Test
  void exportPagesThroughAllRowsInsteadOfHardFailing() {
    // M15: >1000 documents no longer hard-fails; export pages through all.
    when(documentRepository.countByPatientId(patient.getId())).thenReturn(1001L);
    when(manualEventRepository.countByPatientId(patient.getId())).thenReturn(0L);
    when(labResultRepository.countByPatientId(patient.getId())).thenReturn(0L);
    Document document = document();
    java.util.List<Document> firstPage = java.util.Collections.nCopies(1000, document);
    when(documentRepository.findByPatientIdOrderByCreatedAtAscIdAsc(eq(patient.getId()), any()))
        .thenReturn(firstPage, List.of(document));
    when(manualEventRepository
        .findByPatientIdOrderByEventDateAscCreatedAtAscIdAsc(eq(patient.getId()), any()))
        .thenReturn(new PageImpl<>(List.of()));
    when(labResultRepository.findByDocumentIdIn(any())).thenReturn(List.of());
    when(consentRecordRepository.findByPatientIdOrderByConcedidoEmAscIdAsc(patient.getId()))
        .thenReturn(List.of(consent));
    lenient().when(documentStorage.createDownloadUrl(any(), any(), any(), any()))
        .thenReturn(new DocumentStorage.PresignedDownload(
            "https://storage.example/download", Instant.now().plusSeconds(600)));

    var export = service.exportData(patient.getUser().getId());

    assertEquals(1001, export.documents().size());
    assertTrue(export.manifest().complete());
    assertEquals(1001, export.manifest().documentCount());
  }

  @Test
  void revokeIsIdempotentAndReconsentRequeuesBlockedDocuments() {
    when(consentRecordRepository.findByPatientIdAndRevogadoEmIsNull(patient.getId()))
        .thenReturn(Optional.of(consent), Optional.empty(), Optional.empty());
    ConsentRecord restoredConsent = consent(patient);
    restoredConsent.setVersaoTermo("2026-12-08-v2");
    when(consentRecordRepository.findByPatientIdOrderByConcedidoEmAscIdAsc(patient.getId()))
        .thenReturn(List.of(consent), List.of(consent),
            List.of(consent, restoredConsent));

    var revoked = service.revokeConsent(patient.getUser().getId());
    var revokedAgain = service.revokeConsent(patient.getUser().getId());

    assertFalse(revoked.consentActive());
    assertFalse(revokedAgain.consentActive());
    assertNotNull(consent.getRevogadoEm());
    verify(consentRecordRepository).saveAndFlush(consent);

    when(termoService.getVersao()).thenReturn("2026-12-08-v2");
    when(termoService.getHash()).thenReturn("hash-v2");
    when(consentRecordRepository.saveAndFlush(any(ConsentRecord.class)))
        .thenAnswer(invocation -> {
          ConsentRecord saved = invocation.getArgument(0);
          saved.setId(UUID.randomUUID());
          return saved;
        });
    Document queued = document();
    when(documentRepository.findByPatientIdAndStatusInOrderByCreatedAtAscIdAsc(
        eq(patient.getId()), any(), any())).thenReturn(List.of(queued));

    var restored = service.reconsent(patient.getUser().getId(),
        new PrivacyDtos.ReconsentRequest("2026-12-08-v2", "hash-v2", true));

    assertTrue(restored.consentActive());
    verify(extractionQueue).enqueue(queued.getId());
  }

  @Test
  void deletionRequiresConfirmationAndPasswordThenRevokesSessions() {
    ApiException confirmation = assertThrows(ApiException.class, () ->
        service.requestDeletion(patient.getUser().getId(),
            new PrivacyDtos.DeleteAccountRequest("senha", "excluir")));
    assertEquals("deletion_confirmation_invalid", confirmation.getCodigo());

    when(passwordEncoder.matches("errada", "hash")).thenReturn(false);
    ApiException password = assertThrows(ApiException.class, () ->
        service.requestDeletion(patient.getUser().getId(),
            new PrivacyDtos.DeleteAccountRequest("errada", "EXCLUIR MINHA CONTA")));
    assertEquals("credenciais_invalidas", password.getCodigo());
    assertNull(patient.getDeletionRequestedAt());

    when(passwordEncoder.matches("correta", "hash")).thenReturn(true);
    var status = service.requestDeletion(patient.getUser().getId(),
        new PrivacyDtos.DeleteAccountRequest("correta", "EXCLUIR MINHA CONTA"));

    assertNotNull(status.deletionRequestedAt());
    assertEquals(
        status.deletionRequestedAt().plusSeconds(30L * 24 * 3600), status.purgeAfter());
    assertFalse(patient.getUser().isAtivo());
    verify(refreshTokenRepository).revokeAllForUser(eq(patient.getUser().getId()), any());
    verify(userRepository).saveAndFlush(patient.getUser());
    verify(patientRepository).saveAndFlush(patient);
  }

  @Test
  void statusDoesNotInventPrivacyContact() {
    when(consentRecordRepository.findByPatientIdOrderByConcedidoEmAscIdAsc(patient.getId()))
        .thenReturn(List.of(consent));

    var status = service.status(patient.getUser().getId());

    assertNull(status.privacyContactEmail());
    assertFalse(status.privacyContactConfigured());
  }

  private Patient patient() {
    User doctorUser = user("medica@example.com", PapelUsuario.MEDICO);
    Doctor doctor = new Doctor();
    doctor.setId(UUID.randomUUID());
    doctor.setUser(doctorUser);
    doctor.setNome("Dra. Exemplo");
    doctor.setCrm("123456");
    doctor.setCrmUf("SP");

    User user = user("paciente@example.com", PapelUsuario.PACIENTE);
    Patient created = new Patient();
    created.setId(UUID.randomUUID());
    created.setUser(user);
    created.setDoctor(doctor);
    created.setNome("Maria Silva");
    created.setDataNascimento(LocalDate.of(1980, 1, 2));
    created.setSexo(SexoPaciente.FEMININO);
    created.setTelefone("11999999999");
    created.setEmail(user.getEmail());
    created.setCidade("São Paulo");
    created.setDiagnosticoInformado("Diagnóstico informado");
    created.setDiagnosticoValidado("SECRET_VALIDATED");
    created.setTratamentoAtual("SECRET_TREATMENT");
    created.setMedicoAssistente("Dra. Exemplo");
    created.setServicoReferencia("Serviço");
    created.setCriadoEm(Instant.now());
    created.setAtualizadoEm(Instant.now());
    return created;
  }

  private User user(String email, PapelUsuario role) {
    User user = new User();
    user.setId(UUID.randomUUID());
    user.setEmail(email);
    user.setSenhaHash("hash");
    user.setPapel(role);
    user.setAtivo(true);
    user.setCriadoEm(Instant.now());
    return user;
  }

  private ConsentRecord consent(Patient owner) {
    ConsentRecord created = new ConsentRecord();
    created.setId(UUID.randomUUID());
    created.setPatient(owner);
    created.setVersaoTermo("2026-11-30-v1");
    created.setTextoHash("hash-v1");
    created.setConcedidoEm(Instant.now());
    return created;
  }

  private Document document() {
    Document created = new Document();
    created.setId(UUID.randomUUID());
    created.setPatient(patient);
    created.setTitle("Hemograma");
    created.setCategory(DocumentCategory.LABORATORY);
    created.setDocumentDate(LocalDate.of(2026, 4, 18));
    created.setOriginalFilename("hemograma.pdf");
    created.setContentType("application/pdf");
    created.setSizeBytes(1234);
    created.setStorageKey("documents/secret/original.pdf");
    created.setStatus(DocumentStatus.EXTRACTED);
    created.setUploadedAt(Instant.now());
    created.setCreatedAt(Instant.now());
    created.setUpdatedAt(Instant.now());
    return created;
  }

  private LabResult lab(Document document) {
    LabResult created = new LabResult();
    created.setId(UUID.randomUUID());
    created.setDocument(document);
    created.setPatient(patient);
    created.setParameterCode("neutrophils");
    created.setParameterName("Segmentados");
    created.setValueNumeric(new BigDecimal("850"));
    created.setComparator("=");
    created.setUnit("/µL");
    created.setCreatedAt(Instant.now());
    created.setUpdatedAt(Instant.now());
    return created;
  }

  private ManualEvent event() {
    ManualEvent created = new ManualEvent();
    created.setId(UUID.randomUUID());
    created.setPatient(patient);
    created.setEventType(ManualEventType.CHEMOTHERAPY);
    created.setEventDate(LocalDate.of(2026, 4, 25));
    created.setTitle("Ciclo 1");
    created.setCreatedAt(Instant.now());
    created.setUpdatedAt(Instant.now());
    return created;
  }
}
