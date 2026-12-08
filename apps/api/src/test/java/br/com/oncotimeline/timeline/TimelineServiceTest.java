package br.com.oncotimeline.timeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
import br.com.oncotimeline.documents.DocumentRepository;
import br.com.oncotimeline.documents.DocumentStatus;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.User;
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
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

@ExtendWith(MockitoExtension.class)
class TimelineServiceTest {

  @Mock
  private ManualEventRepository manualEventRepository;
  @Mock
  private DocumentRepository documentRepository;
  @Mock
  private PatientRepository patientRepository;
  @Mock
  private DoctorRepository doctorRepository;
  @Mock
  private PatientAccessGuard patientAccessGuard;
  @Mock
  private AuditService auditService;

  private TimelineService service;
  private Doctor doctor;
  private Patient patient;
  private ManualEvent event;

  @BeforeEach
  void setup() {
    lenient().when(patientAccessGuard.status(any()))
        .thenReturn(PatientAccessGuard.AccessStatus.ACTIVE);
    lenient().when(patientAccessGuard.isActive(any())).thenReturn(true);
    service = new TimelineService(
        manualEventRepository, documentRepository, patientRepository,
        doctorRepository, patientAccessGuard, auditService);
    doctor = doctor();
    patient = patient(doctor);
    event = event(patient, ManualEventType.CHEMOTHERAPY, LocalDate.of(2026, 5, 10));
  }

  @Test
  void patientCreatesFutureEventWithTrimmedOptionalTitleAndAuditWithoutFreeText() {
    stubPatient();
    when(manualEventRepository.saveAndFlush(any(ManualEvent.class))).thenAnswer(invocation -> {
      ManualEvent saved = invocation.getArgument(0);
      saved.setId(UUID.randomUUID());
      saved.setCreatedAt(Instant.now());
      saved.setUpdatedAt(Instant.now());
      return saved;
    });

    var created = service.createPatientEvent(patient.getUser().getId(),
        new TimelineDtos.ManualEventRequest(
            ManualEventType.MEDICAL_CONSULTATION, LocalDate.of(2027, 1, 15),
            "  Retorno agendado  "));

    assertEquals("Retorno agendado", created.title());
    assertEquals(LocalDate.of(2027, 1, 15), created.eventDate());
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> metadata = ArgumentCaptor.forClass(Map.class);
    verify(auditService).registrar(any(), eq(patient.getUser().getId()),
        eq("manual_event.created"), eq("manual_event"), any(), eq(patient),
        metadata.capture(), any());
    assertTrue(metadata.getValue().isEmpty());
  }

  @Test
  void patientCrudIsOwnershipScoped() {
    Patient otherPatient = patient(doctor);
    event.setPatient(otherPatient);
    stubPatient();
    stubEvent();

    assertEquals("access_denied", assertThrows(ApiException.class, () ->
        service.getPatientEvent(patient.getUser().getId(), event.getId())).getCodigo());
    assertEquals("access_denied", assertThrows(ApiException.class, () ->
        service.updatePatientEvent(patient.getUser().getId(), event.getId(),
            request(ManualEventType.SURGERY, LocalDate.of(2026, 5, 11), null))).getCodigo());
    assertEquals("access_denied", assertThrows(ApiException.class, () ->
        service.deletePatientEvent(patient.getUser().getId(), event.getId())).getCodigo());
    verify(manualEventRepository, never()).delete(any());
  }

  @Test
  void patientUpdateClearsStaleDoctorComplementWhenEventIdentityChanges() {
    stubPatient();
    stubEvent();
    event.setDoctorComplement("Ciclo 2");
    event.setDoctorComplementedAt(Instant.now());
    event.setDoctorComplementedBy(doctor);
    when(manualEventRepository.saveAndFlush(event)).thenReturn(event);

    var updated = service.updatePatientEvent(patient.getUser().getId(), event.getId(),
        request(ManualEventType.CHEMOTHERAPY, LocalDate.of(2026, 5, 12), "Quimio"));

    assertNull(updated.doctorComplement());
    assertNull(updated.doctorComplementedAt());
    assertNull(updated.doctorComplementedBy());
  }

  @Test
  void linkedDoctorComplementsAndUnlinkedDoctorCannot() {
    stubEvent();
    when(doctorRepository.findByUserId(doctor.getUser().getId()))
        .thenReturn(Optional.of(doctor));
    when(manualEventRepository.saveAndFlush(event)).thenReturn(event);

    var complemented = service.complementDoctorEvent(doctor.getUser().getId(), event.getId(),
        new TimelineDtos.DoctorComplementRequest("  Ciclo 2 de 6  "));

    assertEquals("Ciclo 2 de 6", complemented.doctorComplement());
    assertEquals(doctor.getId(), complemented.doctorComplementedBy());

    Doctor otherDoctor = doctor();
    when(doctorRepository.findByUserId(otherDoctor.getUser().getId()))
        .thenReturn(Optional.of(otherDoctor));
    ApiException error = assertThrows(ApiException.class, () ->
        service.complementDoctorEvent(otherDoctor.getUser().getId(), event.getId(),
            new TimelineDtos.DoctorComplementRequest("Não deve gravar")));
    assertEquals(403, error.getStatus().value());
  }

  @Test
  void doctorTimelineRequiresLink() {
    Doctor otherDoctor = doctor();
    when(doctorRepository.findByUserId(otherDoctor.getUser().getId()))
        .thenReturn(Optional.of(otherDoctor));
    when(patientRepository.findById(patient.getId())).thenReturn(Optional.of(patient));

    ApiException error = assertThrows(ApiException.class, () ->
        service.doctorTimeline(otherDoctor.getUser().getId(), patient.getId(),
            null, null, null, 0, 50));

    assertEquals("access_denied", error.getCodigo());
    verify(manualEventRepository, never()).findTimelineEvents(any(), any(), any(), any(), any());
    verify(documentRepository, never()).findTimelineDocuments(any(), any(), any(), any(), any());
  }

  @Test
  void timelineMergesDocumentsAndEventsDeterministicallyWithoutDoctorOnlyData() {
    stubPatient();
    ManualEvent sameDayEvent = event(patient, ManualEventType.BIOPSY,
        LocalDate.of(2026, 4, 18));
    sameDayEvent.setCreatedAt(Instant.parse("2026-04-18T12:00:00Z"));
    ManualEvent laterEvent = event(patient, ManualEventType.HOSPITALIZATION,
        LocalDate.of(2026, 5, 1));
    Document document = document(patient, LocalDate.of(2026, 4, 18));
    document.setCreatedAt(Instant.parse("2026-04-18T10:00:00Z"));
    document.setDoctorOnlyData("{\"conclusion\":\"secret\"}");
    document.setExtractionError("internal");

    when(manualEventRepository.countTimelineEvents(
        eq(patient.getId()), eq(null), eq(null), eq(null))).thenReturn(2L);
    when(documentRepository.countTimelineDocuments(
        eq(patient.getId()), eq(null), eq(null), eq(null))).thenReturn(1L);
    when(manualEventRepository.findTimelineEvents(
        eq(patient.getId()), eq(null), eq(null), eq(null), any()))
        .thenReturn(List.of(sameDayEvent, laterEvent));
    when(documentRepository.findTimelineDocuments(
        eq(patient.getId()), eq(null), eq(null), eq(null), any()))
        .thenReturn(List.of(document));

    var timeline = service.patientTimeline(
        patient.getUser().getId(), null, null, null, 0, 50);

    assertEquals(3, timeline.total());
    assertEquals(List.of("upload", "manual", "manual"),
        timeline.items().stream().map(TimelineDtos.TimelineItem::origin).toList());
    assertEquals(JourneyPhase.DIAGNOSIS, timeline.items().get(0).journeyPhase());
    assertEquals(JourneyPhase.DIAGNOSIS, timeline.items().get(1).journeyPhase());
    assertNull(timeline.items().get(2).journeyPhase());
    assertFalse(timeline.toString().contains("secret"));
    List<String> components = Arrays.stream(
            TimelineDtos.TimelineItem.class.getRecordComponents())
        .map(component -> component.getName())
        .toList();
    assertFalse(components.contains("doctorOnlyData"));
    assertFalse(components.contains("extractionError"));
    assertFalse(components.contains("alert"));
    assertFalse(components.contains("report"));
  }

  @Test
  void timelineTypeAndPeriodFiltersSelectOnlyMatchingSource() {
    stubPatient();
    LocalDate from = LocalDate.of(2026, 4, 1);
    LocalDate to = LocalDate.of(2026, 4, 30);
    when(manualEventRepository.countTimelineEvents(
        patient.getId(), ManualEventType.BIOPSY.name(), from, to)).thenReturn(1L);
    when(manualEventRepository.findTimelineEvents(
        eq(patient.getId()), eq(ManualEventType.BIOPSY.name()), eq(from), eq(to), any()))
        .thenReturn(List.of(event(patient, ManualEventType.BIOPSY, LocalDate.of(2026, 4, 18))));

    var timeline = service.patientTimeline(
        patient.getUser().getId(), "biopsy", from, to, 0, 50);

    assertEquals(1, timeline.total());
    assertEquals("biopsy", timeline.items().get(0).type());
    verify(documentRepository, never()).countTimelineDocuments(any(), any(), any(), any());
    verify(documentRepository, never()).findTimelineDocuments(any(), any(), any(), any(), any());
  }

  @Test
  void timelineRejectsInvalidTypePeriodAndPagination() {
    stubPatient();
    assertEquals("invalid_timeline_type", assertThrows(ApiException.class, () ->
        service.patientTimeline(patient.getUser().getId(), "alert", null, null, 0, 50))
        .getCodigo());
    assertEquals("invalid_date_range", assertThrows(ApiException.class, () ->
        service.patientTimeline(patient.getUser().getId(), null,
            LocalDate.of(2026, 5, 1), LocalDate.of(2026, 4, 1), 0, 50)).getCodigo());
    assertEquals("invalid_pagination", assertThrows(ApiException.class, () ->
        service.patientTimeline(patient.getUser().getId(), null, null, null, 1001, 50))
        .getCodigo());
  }

  @Test
  void patientEventListUsesChronologicalRepositoryPage() {
    stubPatient();
    when(manualEventRepository.findByPatientIdOrderByEventDateAscCreatedAtAscIdAsc(
        patient.getId(), PageRequest.of(0, 50)))
        .thenReturn(new PageImpl<>(List.of(event), PageRequest.of(0, 50), 1));

    var list = service.listPatientEvents(patient.getUser().getId(), 0, 50);

    assertEquals(1, list.total());
    assertEquals(event.getId(), list.events().get(0).id());
  }

  private TimelineDtos.ManualEventRequest request(
      ManualEventType type, LocalDate date, String title) {
    return new TimelineDtos.ManualEventRequest(type, date, title);
  }

  private void stubPatient() {
    when(patientRepository.findByUserId(patient.getUser().getId()))
        .thenReturn(Optional.of(patient));
  }

  private void stubEvent() {
    when(manualEventRepository.findById(event.getId())).thenReturn(Optional.of(event));
  }

  private Doctor doctor() {
    User user = new User();
    user.setId(UUID.randomUUID());
    Doctor result = new Doctor();
    result.setId(UUID.randomUUID());
    result.setUser(user);
    return result;
  }

  private Patient patient(Doctor linkedDoctor) {
    User user = new User();
    user.setId(UUID.randomUUID());
    Patient result = new Patient();
    result.setId(UUID.randomUUID());
    result.setUser(user);
    result.setDoctor(linkedDoctor);
    return result;
  }

  private ManualEvent event(Patient owner, ManualEventType type, LocalDate date) {
    ManualEvent result = new ManualEvent();
    result.setId(UUID.randomUUID());
    result.setPatient(owner);
    result.setEventType(type);
    result.setEventDate(date);
    result.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
    result.setUpdatedAt(Instant.parse("2026-01-01T00:00:00Z"));
    return result;
  }

  private Document document(Patient owner, LocalDate date) {
    Document result = new Document();
    result.setId(UUID.randomUUID());
    result.setPatient(owner);
    result.setTitle("Anatomopatológico");
    result.setCategory(DocumentCategory.PATHOLOGY);
    result.setDocumentDate(date);
    result.setStatus(DocumentStatus.CONFIRMED);
    result.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
    result.setUpdatedAt(Instant.parse("2026-01-01T00:00:00Z"));
    return result;
  }
}
