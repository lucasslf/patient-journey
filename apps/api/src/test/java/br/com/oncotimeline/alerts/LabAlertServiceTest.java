package br.com.oncotimeline.alerts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.privacy.PatientAccessGuard;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.documents.Document;
import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.DocumentStatus;
import br.com.oncotimeline.documents.LabResult;
import br.com.oncotimeline.documents.LabResultRepository;
import br.com.oncotimeline.domain.AtorTipo;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.User;
import java.math.BigDecimal;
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

@ExtendWith(MockitoExtension.class)
class LabAlertServiceTest {

  @Mock
  private LabAlertRepository labAlertRepository;
  @Mock
  private LabResultRepository labResultRepository;
  @Mock
  private DoctorRepository doctorRepository;
  @Mock
  private PatientRepository patientRepository;
  @Mock
  private PatientAccessGuard patientAccessGuard;
  @Mock
  private AuditService auditService;

  private LabAlertService service;
  private Doctor doctor;
  private Patient patient;
  private Document document;

  @BeforeEach
  void setup() {
    lenient().when(patientAccessGuard.status(any()))
        .thenReturn(PatientAccessGuard.AccessStatus.ACTIVE);
    lenient().when(patientAccessGuard.hasProcessingConsent(any())).thenReturn(true);
    service = new LabAlertService(
        labAlertRepository, labResultRepository, doctorRepository, patientRepository,
        patientAccessGuard, auditService);
    doctor = doctor();
    patient = patient(doctor);
    document = document(patient);
  }

  @Test
  void reconcileCreatesActiveAlertFromExtractedCriticalResult() {
    LabResult result = labResult("neutrophils", "Segmentados", "850", "=", "/µL");
    when(labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId()))
        .thenReturn(List.of(result));
    when(labAlertRepository.findByDocumentIdAndStatusInOrderByCreatedAtDescIdDesc(
        eq(document.getId()), any())).thenReturn(List.of());
    when(labAlertRepository.saveAndFlush(any(LabAlert.class))).thenAnswer(invocation -> {
      LabAlert alert = invocation.getArgument(0);
      alert.setId(UUID.randomUUID());
      return alert;
    });

    service.reconcileDocument(document, AtorTipo.PACIENTE, patient.getUser().getId());

    ArgumentCaptor<LabAlert> captor = ArgumentCaptor.forClass(LabAlert.class);
    verify(labAlertRepository).saveAndFlush(captor.capture());
    LabAlert created = captor.getValue();
    assertEquals(LabAlertStatus.ACTIVE, created.getStatus());
    assertEquals(LabAlertSourceState.EXTRACTED, created.getSourceState());
    assertEquals("neutrophils_low", created.getRuleCode());
    assertEquals(doctor, created.getDoctor());

    @SuppressWarnings("unchecked")
    ArgumentCaptor<java.util.Map<String, Object>> metadata =
        ArgumentCaptor.forClass(java.util.Map.class);
    verify(auditService).registrar(eq(AtorTipo.PACIENTE), eq(patient.getUser().getId()),
        eq("lab_alert.created"), eq("lab_alert"), eq(created.getId().toString()),
        eq(patient), metadata.capture(), any());
    assertFalse(metadata.getValue().toString().contains("850"));
  }

  @Test
  void reconcileUpdatesOpenAlertInsteadOfDuplicatingAndTracksConfirmation() {
    document.setStatus(DocumentStatus.CONFIRMED);
    document.setPatientConfirmedAt(Instant.now());
    LabResult replacement = labResult("neutrophils", "Segmentados", "700", "=", "/µL");
    LabAlert existing = alert(LabAlertStatus.ACKNOWLEDGED, "850");
    existing.setAcknowledgedAt(Instant.now());
    existing.setAcknowledgedBy(doctor);
    when(labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId()))
        .thenReturn(List.of(replacement));
    when(labAlertRepository.findByDocumentIdAndStatusInOrderByCreatedAtDescIdDesc(
        eq(document.getId()), any())).thenReturn(List.of(existing));

    service.reconcileDocument(document, AtorTipo.PACIENTE, patient.getUser().getId());

    assertEquals(LabAlertStatus.ACKNOWLEDGED, existing.getStatus());
    assertEquals(new BigDecimal("700"), existing.getValueNumeric());
    assertEquals(replacement, existing.getLabResult());
    assertEquals(LabAlertSourceState.PATIENT_CONFIRMED, existing.getSourceState());
    verify(labAlertRepository, never()).saveAndFlush(any());
    verify(labAlertRepository).save(existing);
  }

  @Test
  void correctionToNonCriticalAutoResolvesAndRemovalHasDistinctReason() {
    LabAlert corrected = alert(LabAlertStatus.ACTIVE, "850");
    when(labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId()))
        .thenReturn(List.of(labResult("neutrophils", "Segmentados", "1500", "=", "/µL")));
    when(labAlertRepository.findByDocumentIdAndStatusInOrderByCreatedAtDescIdDesc(
        eq(document.getId()), any())).thenReturn(List.of(corrected));

    service.reconcileDocument(document, AtorTipo.MEDICO, doctor.getUser().getId());

    assertEquals(LabAlertStatus.RESOLVED, corrected.getStatus());
    assertEquals(LabAlertResolutionReason.CORRECTED_VALUE, corrected.getResolutionReason());

    LabAlert removed = alert(LabAlertStatus.ACTIVE, "850");
    when(labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId()))
        .thenReturn(List.of());
    when(labAlertRepository.findByDocumentIdAndStatusInOrderByCreatedAtDescIdDesc(
        eq(document.getId()), any())).thenReturn(List.of(removed));

    service.reconcileDocument(document, AtorTipo.MEDICO, doctor.getUser().getId());

    assertEquals(LabAlertStatus.RESOLVED, removed.getStatus());
    assertEquals(LabAlertResolutionReason.RESULT_REMOVED, removed.getResolutionReason());
  }

  @Test
  void percentResultDoesNotCreateAlert() {
    when(labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId()))
        .thenReturn(List.of(
            labResult("neutrophils_percent", "Segmentados %", "1", "=", "%")));
    when(labAlertRepository.findByDocumentIdAndStatusInOrderByCreatedAtDescIdDesc(
        eq(document.getId()), any())).thenReturn(List.of());

    service.reconcileDocument(document, AtorTipo.PACIENTE, patient.getUser().getId());

    verify(labAlertRepository, never()).saveAndFlush(any());
  }

  @Test
  void acknowledgeAndResolveAreLinkedDoctorOnlyAndIdempotent() {
    LabAlert alert = alert(LabAlertStatus.ACTIVE, "850");
    when(doctorRepository.findByUserId(doctor.getUser().getId()))
        .thenReturn(Optional.of(doctor));
    when(labAlertRepository.findById(alert.getId())).thenReturn(Optional.of(alert));

    var acknowledged = service.acknowledge(doctor.getUser().getId(), alert.getId());
    var acknowledgedAgain = service.acknowledge(doctor.getUser().getId(), alert.getId());
    var resolved = service.resolve(doctor.getUser().getId(), alert.getId());
    var resolvedAgain = service.resolve(doctor.getUser().getId(), alert.getId());

    assertEquals(LabAlertStatus.ACKNOWLEDGED, acknowledged.status());
    assertEquals(LabAlertStatus.ACKNOWLEDGED, acknowledgedAgain.status());
    assertEquals(LabAlertStatus.RESOLVED, resolved.status());
    assertEquals(LabAlertResolutionReason.DOCTOR_RESOLVED, resolvedAgain.resolutionReason());
    assertThrows(ApiException.class,
        () -> service.acknowledge(doctor.getUser().getId(), alert.getId()));

    Doctor otherDoctor = doctor();
    LabAlert otherAlert = alert(LabAlertStatus.ACTIVE, "850");
    when(doctorRepository.findByUserId(otherDoctor.getUser().getId()))
        .thenReturn(Optional.of(otherDoctor));
    when(labAlertRepository.findById(otherAlert.getId())).thenReturn(Optional.of(otherAlert));
    ApiException denied = assertThrows(ApiException.class,
        () -> service.resolve(otherDoctor.getUser().getId(), otherAlert.getId()));
    assertEquals(403, denied.getStatus().value());
  }

  @Test
  void listPatientAlertsIsLinkedDoctorOnlyWithActiveCount() {
    LabAlert alert = alert(LabAlertStatus.ACTIVE, "850");
    when(doctorRepository.findByUserId(doctor.getUser().getId()))
        .thenReturn(Optional.of(doctor));
    when(patientRepository.findById(patient.getId())).thenReturn(Optional.of(patient));
    when(labAlertRepository.findForPatient(eq(patient.getId()), eq(null), any()))
        .thenReturn(List.of(alert));
    when(labAlertRepository.countDistinctActiveForPatient(patient.getId()))
        .thenReturn(1L);

    var result = service.listPatientAlerts(doctor.getUser().getId(), patient.getId(), null);

    assertEquals(1, result.activeCount());
    assertEquals("neutrophils_low", result.alerts().get(0).ruleCode());

    Doctor otherDoctor = doctor();
    when(doctorRepository.findByUserId(otherDoctor.getUser().getId()))
        .thenReturn(Optional.of(otherDoctor));
    assertThrows(ApiException.class, () ->
        service.listPatientAlerts(otherDoctor.getUser().getId(), patient.getId(), null));
  }

  @Test
  void resolvedAlertDoesNotResurrectOnRoutineRevalidateButWorseReopens() {
    LabAlert resolved = alert(LabAlertStatus.RESOLVED, "850");
    resolved.setResolvedAt(Instant.now());
    when(labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId()))
        .thenReturn(List.of(labResult("neutrophils", "Segmentados", "800", "=", "/µL")));
    when(labAlertRepository.findByDocumentIdAndStatusInOrderByCreatedAtDescIdDesc(
        eq(document.getId()), any())).thenReturn(List.of());
    when(labAlertRepository
        .findFirstByDocumentIdAndRuleCodeAndStatusOrderByResolvedAtDescIdDesc(
            eq(document.getId()), eq("neutrophils_low"), eq(LabAlertStatus.RESOLVED)))
        .thenReturn(Optional.of(resolved));

    service.reconcileDocument(document, AtorTipo.MEDICO, doctor.getUser().getId());
    verify(labAlertRepository, never()).saveAndFlush(any());

    when(labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId()))
        .thenReturn(List.of(labResult("neutrophils", "Segmentados", "600", "=", "/µL")));
    when(labAlertRepository.saveAndFlush(any(LabAlert.class)))
        .thenAnswer(invocation -> {
          LabAlert created = invocation.getArgument(0);
          created.setId(UUID.randomUUID());
          return created;
        });
    service.reconcileDocument(document, AtorTipo.MEDICO, doctor.getUser().getId());
    verify(labAlertRepository).saveAndFlush(any(LabAlert.class));
  }

  @Test
  void acknowledgedWorseningRebadges() {
    LabAlert existing = alert(LabAlertStatus.ACKNOWLEDGED, "850");
    existing.setAcknowledgedAt(Instant.now());
    existing.setAcknowledgedBy(doctor);
    when(labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId()))
        .thenReturn(List.of(labResult("neutrophils", "Segmentados", "500", "=", "/µL")));
    when(labAlertRepository.findByDocumentIdAndStatusInOrderByCreatedAtDescIdDesc(
        eq(document.getId()), any())).thenReturn(List.of(existing));

    service.reconcileDocument(document, AtorTipo.PACIENTE, patient.getUser().getId());

    assertEquals(LabAlertStatus.ACTIVE, existing.getStatus());
    assertEquals(null, existing.getAcknowledgedAt());
  }

  @Test
  void patientCorrectionOfUnseenAlertKeepsBadgeFlaggedUntilDoctorAcks() {
    LabAlert unseen = alert(LabAlertStatus.ACTIVE, "850");
    when(labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId()))
        .thenReturn(List.of(labResult("neutrophils", "Segmentados", "1500", "=", "/µL")));
    when(labAlertRepository.findByDocumentIdAndStatusInOrderByCreatedAtDescIdDesc(
        eq(document.getId()), any())).thenReturn(List.of(unseen));

    service.reconcileDocument(document, AtorTipo.PACIENTE, patient.getUser().getId());

    assertEquals(LabAlertStatus.ACTIVE, unseen.getStatus());
    org.junit.jupiter.api.Assertions.assertTrue(unseen.isNeedsDoctorReview());
    assertEquals(LabAlertSourceState.EXTRACTED, unseen.getSourceState());

    when(doctorRepository.findByUserId(doctor.getUser().getId()))
        .thenReturn(Optional.of(doctor));
    when(labAlertRepository.findById(unseen.getId())).thenReturn(Optional.of(unseen));
    var acked = service.acknowledge(doctor.getUser().getId(), unseen.getId());
    assertEquals(LabAlertStatus.RESOLVED, acked.status());
    assertFalse(acked.needsDoctorReview());
  }

  @Test
  void duplicateAndStaleCreationsAreSuppressed() {
    when(labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId()))
        .thenReturn(List.of(labResult("neutrophils", "Segmentados", "850", "=", "/µL")));
    when(labAlertRepository.findByDocumentIdAndStatusInOrderByCreatedAtDescIdDesc(
        eq(document.getId()), any())).thenReturn(List.of());
    when(labAlertRepository
        .existsByPatientIdAndRuleCodeAndValueNumericAndComparatorAndUnitAndResultDateAndStatusInAndDocumentIdNot(
            any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(true);

    service.reconcileDocument(document, AtorTipo.PACIENTE, patient.getUser().getId());
    verify(labAlertRepository, never()).saveAndFlush(any());
  }

  private LabAlert alert(LabAlertStatus status, String value) {
    LabAlert alert = new LabAlert();
    alert.setId(UUID.randomUUID());
    alert.setPatient(patient);
    alert.setDoctor(doctor);
    alert.setDocument(document);
    alert.setRuleCode("neutrophils_low");
    alert.setParameterCode("neutrophils");
    alert.setParameterName("Segmentados");
    alert.setValueNumeric(new BigDecimal(value));
    alert.setComparator("=");
    alert.setUnit("/µL");
    alert.setThresholdNumeric(new BigDecimal("1000"));
    alert.setStatus(status);
    alert.setSourceState(LabAlertSourceState.EXTRACTED);
    alert.setCreatedAt(Instant.now());
    alert.setUpdatedAt(Instant.now());
    return alert;
  }

  private LabResult labResult(
      String code, String name, String value, String comparator, String unit) {
    LabResult result = new LabResult();
    result.setId(UUID.randomUUID());
    result.setDocument(document);
    result.setPatient(patient);
    result.setParameterCode(code);
    result.setParameterName(name);
    result.setValueNumeric(new BigDecimal(value));
    result.setComparator(comparator);
    result.setUnit(unit);
    result.setResultDate(LocalDate.of(2026, 4, 18));
    return result;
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
    result.setStatus(DocumentStatus.EXTRACTED);
    result.setExtractedAt(Instant.now());
    return result;
  }
}
