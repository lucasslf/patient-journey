package br.com.oncotimeline.doctor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import br.com.oncotimeline.alerts.LabAlertService;
import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.privacy.PatientAccessGuard;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.documents.Document;
import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.DocumentRepository;
import br.com.oncotimeline.documents.DocumentStatus;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.InviteStatus;
import br.com.oncotimeline.domain.InviteTokenRepository;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.SexoPaciente;
import br.com.oncotimeline.domain.User;
import br.com.oncotimeline.timeline.ManualEvent;
import br.com.oncotimeline.timeline.ManualEventRepository;
import br.com.oncotimeline.timeline.ManualEventType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

@ExtendWith(MockitoExtension.class)
class DoctorPatientServiceTest {

  @Mock
  private DoctorRepository doctorRepository;
  @Mock
  private PatientRepository patientRepository;
  @Mock
  private InviteTokenRepository inviteTokenRepository;
  @Mock
  private DocumentRepository documentRepository;
  @Mock
  private ManualEventRepository manualEventRepository;
  @Mock
  private LabAlertService labAlertService;
  @Mock
  private PatientAccessGuard patientAccessGuard;
  @Mock
  private AuditService auditService;

  private DoctorPatientService service;
  private Doctor doctor;
  private Patient patient;

  @BeforeEach
  void setup() {
    lenient().when(patientAccessGuard.status(any()))
        .thenReturn(PatientAccessGuard.AccessStatus.ACTIVE);
    lenient().when(patientAccessGuard.isActive(any())).thenReturn(true);
    service = new DoctorPatientService(
        doctorRepository, patientRepository, inviteTokenRepository, documentRepository,
        manualEventRepository, labAlertService, patientAccessGuard, auditService, 5);
    doctor = doctor();
    patient = patient(doctor);
  }

  @Test
  void listPatientsIsDoctorScopedWithSlotsAndRealCounts() {
    stubDoctor();
    when(patientRepository.searchByDoctorId(eq(doctor.getId()), eq("maria"), any()))
        .thenReturn(new PageImpl<>(List.of(patient), PageRequest.of(0, 50), 1));
    stubCounts();
    when(patientRepository.countByDoctorIdAndDischargedAtIsNull(doctor.getId())).thenReturn(1L);
    when(inviteTokenRepository.countByDoctorIdAndStatusAndExpiraEmAfter(
        eq(doctor.getId()), eq(InviteStatus.PENDENTE), any())).thenReturn(2L);

    var result = service.listPatients(doctor.getUser().getId(), " maria ", 0, 50);

    assertEquals(1, result.patients().size());
    assertEquals("Maria Silva", result.patients().get(0).name());
    assertEquals(3, result.patients().get(0).documentCount());
    assertEquals(1, result.patients().get(0).awaitingOptionalCheckCount());
    assertEquals(2, result.patients().get(0).activeAlertCount());
    assertEquals(5, result.slots().limit());
    assertEquals(3, result.slots().occupied());
    assertEquals(2, result.slots().available());
    verify(patientRepository).searchByDoctorId(eq(doctor.getId()), eq("maria"), any());
  }

  @Test
  void clinicalProfileUpdateTrimsClearsAndAuditsOnlyFieldNames() {
    stubDoctor();
    when(patientRepository.findById(patient.getId())).thenReturn(Optional.of(patient));
    stubCounts();
    when(documentRepository.countByPatientIdAndDoctorRelevantTrue(patient.getId()))
        .thenReturn(1L);
    when(documentRepository.countByPatientIdAndIncludeInReportTrue(patient.getId()))
        .thenReturn(1L);

    var updated = service.updateClinicalProfile(
        doctor.getUser().getId(), patient.getId(),
        new DoctorDtos.UpdateClinicalProfileRequest(
            "  Carcinoma ductal invasivo  ", "  Quimioterapia adjuvante  "));

    assertEquals("Carcinoma ductal invasivo", updated.validatedDiagnosis());
    assertEquals("Quimioterapia adjuvante", updated.currentTreatment());

    @SuppressWarnings("unchecked")
    ArgumentCaptor<java.util.Map<String, Object>> metadata =
        ArgumentCaptor.forClass(java.util.Map.class);
    verify(auditService).registrar(any(), eq(doctor.getUser().getId()),
        eq("doctor_patient.profile_updated"), eq("patient"), eq(patient.getId().toString()),
        eq(patient), metadata.capture(), any());
    assertFalse(metadata.getValue().toString().contains("Carcinoma"));
    assertFalse(metadata.getValue().toString().contains("Quimioterapia"));

    var cleared = service.updateClinicalProfile(
        doctor.getUser().getId(), patient.getId(),
        new DoctorDtos.UpdateClinicalProfileRequest(" ", null));
    assertNull(cleared.validatedDiagnosis());
    assertNull(cleared.currentTreatment());
  }

  @Test
  void unlinkedDoctorCannotReadOrUpdateClinicalProfile() {
    Doctor otherDoctor = doctor();
    when(doctorRepository.findByUserId(otherDoctor.getUser().getId()))
        .thenReturn(Optional.of(otherDoctor));
    when(patientRepository.findById(patient.getId())).thenReturn(Optional.of(patient));

    ApiException read = assertThrows(ApiException.class, () ->
        service.getClinicalProfile(otherDoctor.getUser().getId(), patient.getId()));
    ApiException update = assertThrows(ApiException.class, () ->
        service.updateClinicalProfile(otherDoctor.getUser().getId(), patient.getId(),
            new DoctorDtos.UpdateClinicalProfileRequest("Diagnóstico", "Tratamento")));

    assertEquals(403, read.getStatus().value());
    assertEquals(403, update.getStatus().value());
  }

  @Test
  void searchTranslatesTreatmentTermAndReturnsDoctorScopedDocumentsAndEvents() {
    stubDoctor();
    Document document = document(patient);
    ManualEvent event = event(patient);
    when(documentRepository.searchForDoctor(
        eq(doctor.getId()), eq(null), eq("quimioterapia"), eq(null), eq(null), eq(null),
        eq(true), any(), eq(null), eq(null), any()))
        .thenReturn(new PageImpl<>(List.of(document), PageRequest.of(0, 50), 1));
    when(manualEventRepository.searchForDoctor(
        eq(doctor.getId()), eq(null), eq("quimioterapia"), eq(null),
        eq(true), any(), eq(null), eq(null), any()))
        .thenReturn(new PageImpl<>(List.of(event), PageRequest.of(0, 50), 1));

    var result = service.search(
        doctor.getUser().getId(), null, "quimioterapia", null, null, null, null, null, 0, 50);

    assertEquals(1, result.documents().total());
    assertEquals("Maria Silva", result.documents().documents().get(0).patientName());
    assertEquals(1, result.events().total());
    assertEquals(ManualEventType.CHEMOTHERAPY, result.events().events().get(0).eventType());

    @SuppressWarnings("unchecked")
    ArgumentCaptor<java.util.Collection<String>> treatmentTypes =
        ArgumentCaptor.forClass(java.util.Collection.class);
    verify(documentRepository).searchForDoctor(
        eq(doctor.getId()), eq(null), eq("quimioterapia"), eq(null), eq(null), eq(null),
        eq(true), treatmentTypes.capture(), eq(null), eq(null), any());
    assertEquals(List.of("CHEMOTHERAPY"), List.copyOf(treatmentTypes.getValue()));

    @SuppressWarnings("unchecked")
    ArgumentCaptor<java.util.Map<String, Object>> metadata =
        ArgumentCaptor.forClass(java.util.Map.class);
    verify(auditService).registrar(any(), eq(doctor.getUser().getId()),
        eq("doctor_search.read"), eq("search"), eq(null), eq(null), metadata.capture(), any());
    assertFalse(metadata.getValue().toString().contains("quimioterapia"));
  }

  @Test
  void documentOnlyFiltersExcludeEventsAndInvalidSearchIsRejected() {
    stubDoctor();
    when(documentRepository.searchForDoctor(
        eq(doctor.getId()), eq(null), eq(null), eq("LABORATORY"), eq("CONFIRMED"),
        eq(null), eq(false), any(), eq(null), eq(null), any()))
        .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 50), 0));

    var result = service.search(
        doctor.getUser().getId(), null, null, DocumentCategory.LABORATORY,
        DocumentStatus.CONFIRMED, null, null, null, 0, 50);

    assertEquals(0, result.events().total());
    assertThrows(ApiException.class, () -> service.search(
        doctor.getUser().getId(), null, "x".repeat(121), null, null, null, null, null, 0, 50));
    assertThrows(ApiException.class, () -> service.search(
        doctor.getUser().getId(), null, null, null, null, null,
        LocalDate.of(2026, 5, 1), LocalDate.of(2026, 4, 1), 0, 50));
    assertThrows(ApiException.class, () ->
        service.listPatients(doctor.getUser().getId(), null, 1001, 50));
  }

  @Test
  void revokedPatientIsMinimalPlaceholderAndStillOccupiesSlot() {
    stubDoctor();
    when(patientAccessGuard.status(patient))
        .thenReturn(PatientAccessGuard.AccessStatus.CONSENT_REVOKED);
    when(patientRepository.searchByDoctorId(eq(doctor.getId()), eq(null), any()))
        .thenReturn(new PageImpl<>(List.of(patient), PageRequest.of(0, 50), 1));
    when(patientRepository.countByDoctorIdAndDischargedAtIsNull(doctor.getId())).thenReturn(1L);
    when(inviteTokenRepository.countByDoctorIdAndStatusAndExpiraEmAfter(
        eq(doctor.getId()), eq(InviteStatus.PENDENTE), any())).thenReturn(0L);

    var result = service.listPatients(doctor.getUser().getId(), null, 0, 50);
    var summary = result.patients().get(0);

    assertEquals("consent_revoked", summary.accessStatus());
    assertNull(summary.ageYears());
    assertNull(summary.sex());
    assertNull(summary.city());
    assertNull(summary.informedDiagnosis());
    assertEquals(0, summary.documentCount());
    assertEquals(0, summary.activeAlertCount());
    assertNull(summary.lastActivityAt());
    assertEquals(1, result.slots().occupied());
  }

  @Test
  void dischargeFreesSlotBlocksSummaryAndIsIdempotent() {
    stubDoctor();
    when(doctorRepository.findByIdForUpdate(doctor.getId())).thenReturn(Optional.of(doctor));
    when(patientRepository.findByIdForUpdate(patient.getId())).thenReturn(Optional.of(patient));
    when(patientAccessGuard.status(patient))
        .thenReturn(PatientAccessGuard.AccessStatus.ACTIVE)
        .thenReturn(PatientAccessGuard.AccessStatus.DISCHARGED);

    var summary = service.dischargePatient(
        doctor.getUser().getId(), patient.getId(), new DoctorDtos.LinkChangeRequest(true));

    assertEquals("discharged", summary.accessStatus());
    assertNotNull(summary.dischargedAt());
    assertNotNull(patient.getDischargedAt());
    assertEquals(doctor, patient.getDischargedByDoctor());
    assertEquals(0, summary.documentCount());
    assertEquals(0, summary.activeAlertCount());
    verify(patientRepository).saveAndFlush(patient);
    verify(auditService).registrar(any(), eq(doctor.getUser().getId()),
        eq("doctor_patient.discharged"), eq("patient"), eq(patient.getId().toString()),
        eq(patient), any(), any());

    var again = service.dischargePatient(
        doctor.getUser().getId(), patient.getId(), new DoctorDtos.LinkChangeRequest(true));
    assertEquals(summary.dischargedAt(), again.dischargedAt());
  }

  @Test
  void dischargeAfterRevocationIsRefusedSoSlotStaysOccupied() {
    stubDoctor();
    when(doctorRepository.findByIdForUpdate(doctor.getId())).thenReturn(Optional.of(doctor));
    when(patientRepository.findByIdForUpdate(patient.getId())).thenReturn(Optional.of(patient));
    when(patientAccessGuard.status(patient))
        .thenReturn(PatientAccessGuard.AccessStatus.CONSENT_REVOKED);

    ApiException error = assertThrows(ApiException.class, () -> service.dischargePatient(
        doctor.getUser().getId(), patient.getId(), new DoctorDtos.LinkChangeRequest(true)));
    assertEquals(409, error.getStatus().value());
    assertNull(patient.getDischargedAt());
  }

  @Test
  void relinkRequiresConsentAndFreeSlotAndOtherDoctorCannotClaim() {
    stubDoctor();
    patient.setDischargedAt(Instant.now());
    patient.setDischargedByDoctor(doctor);
    when(doctorRepository.findByIdForUpdate(doctor.getId())).thenReturn(Optional.of(doctor));
    when(patientRepository.findByIdForUpdate(patient.getId())).thenReturn(Optional.of(patient));
    when(patientAccessGuard.hasProcessingConsent(patient)).thenReturn(false);
    assertThrows(ApiException.class, () -> service.relinkPatient(
        doctor.getUser().getId(), patient.getId(), new DoctorDtos.LinkChangeRequest(true)));
    assertNotNull(patient.getDischargedAt());

    when(patientAccessGuard.hasProcessingConsent(patient)).thenReturn(true);
    when(patientRepository.countByDoctorIdAndDischargedAtIsNull(doctor.getId()))
        .thenReturn(5L);
    when(inviteTokenRepository.countByDoctorIdAndStatusAndExpiraEmAfter(
        eq(doctor.getId()), eq(InviteStatus.PENDENTE), any())).thenReturn(0L);
    ApiException full = assertThrows(ApiException.class, () -> service.relinkPatient(
        doctor.getUser().getId(), patient.getId(), new DoctorDtos.LinkChangeRequest(true)));
    assertEquals("limite_vagas", full.getCodigo());

    when(patientRepository.countByDoctorIdAndDischargedAtIsNull(doctor.getId()))
        .thenReturn(4L);
    when(patientAccessGuard.status(patient))
        .thenReturn(PatientAccessGuard.AccessStatus.ACTIVE);
    stubCounts();
    var relinked = service.relinkPatient(
        doctor.getUser().getId(), patient.getId(), new DoctorDtos.LinkChangeRequest(true));
    assertEquals("active", relinked.accessStatus());
    assertNull(patient.getDischargedAt());
    assertNull(patient.getDischargedByDoctor());

    // Another doctor cannot discharge/relink this patient.
    Doctor other = doctor();
    when(doctorRepository.findByUserId(other.getUser().getId()))
        .thenReturn(Optional.of(other));
    when(doctorRepository.findByIdForUpdate(other.getId())).thenReturn(Optional.of(other));
    ApiException denied = assertThrows(ApiException.class, () -> service.dischargePatient(
        other.getUser().getId(), patient.getId(), new DoctorDtos.LinkChangeRequest(true)));
    assertEquals(403, denied.getStatus().value());
  }


  private void stubDoctor() {
    when(doctorRepository.findByUserId(doctor.getUser().getId()))
        .thenReturn(Optional.of(doctor));
  }

  private void stubCounts() {
    when(documentRepository.countByPatientId(patient.getId())).thenReturn(3L);
    when(manualEventRepository.countByPatientId(patient.getId())).thenReturn(2L);
    when(documentRepository.countByPatientIdAndStatusInAndDoctorValidatedAtIsNull(
        eq(patient.getId()), any())).thenReturn(1L);
    when(manualEventRepository.countByPatientIdAndDoctorComplementIsNull(patient.getId()))
        .thenReturn(1L);
    when(labAlertService.activeCountForPatient(patient.getId())).thenReturn(2L);
    when(documentRepository.findFirstByPatientIdOrderByCreatedAtDescIdDesc(patient.getId()))
        .thenReturn(Optional.of(document(patient)));
    when(documentRepository.findFirstByPatientIdOrderByUpdatedAtDescIdDesc(patient.getId()))
        .thenReturn(Optional.of(document(patient)));
    when(manualEventRepository.findFirstByPatientIdOrderByUpdatedAtDescIdDesc(patient.getId()))
        .thenReturn(Optional.of(event(patient)));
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
    result.setDataNascimento(LocalDate.of(1978, 4, 12));
    result.setSexo(SexoPaciente.FEMININO);
    result.setTelefone("(71) 99999-0000");
    result.setEmail("maria@example.com");
    result.setCidade("Salvador");
    result.setDiagnosticoInformado("Câncer de mama");
    result.setCriadoEm(Instant.parse("2026-12-01T12:00:00Z"));
    result.setAtualizadoEm(Instant.parse("2026-12-02T12:00:00Z"));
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
    result.setStatus(DocumentStatus.CONFIRMED);
    result.setCreatedAt(Instant.parse("2026-12-03T12:00:00Z"));
    result.setUpdatedAt(Instant.parse("2026-12-03T12:00:00Z"));
    return result;
  }

  private ManualEvent event(Patient owner) {
    ManualEvent result = new ManualEvent();
    result.setId(UUID.randomUUID());
    result.setPatient(owner);
    result.setEventType(ManualEventType.CHEMOTHERAPY);
    result.setEventDate(LocalDate.of(2026, 5, 1));
    result.setTitle("Ciclo 1");
    result.setCreatedAt(Instant.parse("2026-12-03T12:00:00Z"));
    result.setUpdatedAt(Instant.parse("2026-12-03T12:00:00Z"));
    return result;
  }
}
