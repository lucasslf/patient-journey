package br.com.oncotimeline.reports;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
import br.com.oncotimeline.documents.LabResult;
import br.com.oncotimeline.documents.LabResultRepository;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.SexoPaciente;
import br.com.oncotimeline.domain.User;
import br.com.oncotimeline.timeline.ManualEvent;
import br.com.oncotimeline.timeline.ManualEventRepository;
import br.com.oncotimeline.timeline.ManualEventType;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.prepost.PreAuthorize;

@ExtendWith(MockitoExtension.class)
class TimelineReportServiceTest {

  @Mock private DoctorRepository doctorRepository;
  @Mock private PatientRepository patientRepository;
  @Mock private DocumentRepository documentRepository;
  @Mock private ManualEventRepository manualEventRepository;
  @Mock private LabResultRepository labResultRepository;
  @Mock private TimelineReportRepository reportRepository;
  @Mock private PatientAccessGuard patientAccessGuard;
  @Mock private AuditService auditService;

  private TimelineReportService service;
  private Doctor doctor;
  private Patient patient;

  @BeforeEach
  void setup() {
    lenient().when(patientAccessGuard.status(any()))
        .thenReturn(PatientAccessGuard.AccessStatus.ACTIVE);
    lenient().when(patientAccessGuard.isActive(any())).thenReturn(true);
    ObjectMapper objectMapper = new ObjectMapper();
    objectMapper.findAndRegisterModules();
    service = new TimelineReportService(
        doctorRepository, patientRepository, documentRepository, manualEventRepository,
        labResultRepository, reportRepository, new TimelineReportGenerator(objectMapper),
        new TimelineImageRenderer(), new TimelinePdfRenderer(), patientAccessGuard, auditService, objectMapper);
    org.springframework.test.util.ReflectionTestUtils.setField(
        service, "entityManager",
        org.mockito.Mockito.mock(jakarta.persistence.EntityManager.class));
    doctor = doctor();
    patient = patient(doctor);
  }

  @Test
  void createsDeterministicReportWithFlagsSectionsAndHonestEmptySections() {
    stubDoctor();
    when(patientRepository.findById(patient.getId())).thenReturn(Optional.of(patient));
    Document pathology = document("Biópsia de mama", DocumentCategory.PATHOLOGY,
        LocalDate.of(2026, 4, 10), true, false);
    pathology.setObjectiveData("{\"examName\":\"Anatomopatológico\",\"fields\":[{\"name\":\"Receptor de estrógeno\",\"value\":\"Positivo 90%\"}]}");
    pathology.setDoctorOnlyData("{\"conclusion\":\"Carcinoma ductal invasivo\"}");
    Document lab = document("Hemograma", DocumentCategory.LABORATORY,
        LocalDate.of(2026, 4, 18), false, true);
    Document unmarked = document("Tomografia", DocumentCategory.IMAGING,
        LocalDate.of(2026, 4, 20), false, false);
    when(documentRepository.findTimelineDocuments(
        eq(patient.getId()), eq(null), eq(LocalDate.of(2026, 4, 1)),
        eq(LocalDate.of(2026, 4, 30)), any()))
        .thenReturn(List.of(unmarked, lab, pathology));
    ManualEvent chemo = event(ManualEventType.CHEMOTHERAPY, LocalDate.of(2026, 4, 25),
        "Ciclo 1");
    when(manualEventRepository.findTimelineEvents(
        eq(patient.getId()), eq(null), eq(LocalDate.of(2026, 4, 1)),
        eq(LocalDate.of(2026, 4, 30)), any()))
        .thenReturn(List.of(chemo));
    LabResult hemoglobin = new LabResult();
    hemoglobin.setId(UUID.randomUUID());
    hemoglobin.setDocument(lab);
    hemoglobin.setPatient(patient);
    hemoglobin.setParameterName("Hemoglobina");
    hemoglobin.setValueNumeric(new BigDecimal("6.8"));
    hemoglobin.setComparator("=");
    hemoglobin.setUnit("g/dL");
    when(labResultRepository.findByDocumentIdIn(any())).thenReturn(List.of(hemoglobin));
    when(reportRepository.saveAndFlush(any())).thenAnswer(invocation -> {
      TimelineReport report = invocation.getArgument(0);
      report.setId(UUID.randomUUID());
      report.setCreatedAt(Instant.now());
      report.setUpdatedAt(Instant.now());
      return report;
    });

    var view = service.create(doctor.getUser().getId(), patient.getId(),
        new TimelineReportDtos.CreateReportRequest(
            LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30)));

    assertEquals(3, view.documentCount());
    assertEquals(1, view.eventCount());
    assertEquals(1, view.includedDocumentCount());
    assertEquals(1, view.relevantDocumentCount());
    assertTrue(view.generatedContent().contains("1. Identificação"));
    assertTrue(view.generatedContent().contains("Diagnóstico validado: Carcinoma ductal"));
    assertTrue(view.generatedContent().contains("Tomografia"));
    assertTrue(view.generatedContent().contains("[incluir no relatório]"));
    assertTrue(view.generatedContent().contains("Receptor de estrógeno: Positivo 90%"));
    assertTrue(view.generatedContent().contains("Hemoglobina: 6,8 g/dL"));
    assertTrue(view.generatedContent().contains("Quimioterapia: Ciclo 1"));
    assertTrue(view.generatedContent().contains(
        "9. Internações e intercorrências\nSem registro no período."));
    assertFalse(view.generatedContent().toLowerCase().contains("recomenda-se"));
    assertFalse(view.edited());

    @SuppressWarnings("unchecked")
    ArgumentCaptor<java.util.Map<String, Object>> metadata =
        ArgumentCaptor.forClass(java.util.Map.class);
    verify(auditService).registrar(any(), eq(doctor.getUser().getId()),
        eq("timeline_report.created"), eq("timeline_report"), any(), eq(patient),
        metadata.capture(), any());
    assertFalse(metadata.getValue().toString().contains("Carcinoma"));
    assertFalse(metadata.getValue().toString().contains("Hemoglobina"));
  }

  @Test
  void emptyPeriodStillCreatesReportAndInvalidPeriodIsRejected() {
    stubDoctor();
    when(patientRepository.findById(patient.getId())).thenReturn(Optional.of(patient));
    when(documentRepository.findTimelineDocuments(any(), any(), any(), any(), any()))
        .thenReturn(List.of());
    when(manualEventRepository.findTimelineEvents(any(), any(), any(), any(), any()))
        .thenReturn(List.of());
    when(reportRepository.saveAndFlush(any())).thenAnswer(invocation -> {
      TimelineReport report = invocation.getArgument(0);
      report.setId(UUID.randomUUID());
      report.setCreatedAt(Instant.now());
      report.setUpdatedAt(Instant.now());
      return report;
    });

    var view = service.create(doctor.getUser().getId(), patient.getId(),
        new TimelineReportDtos.CreateReportRequest(null, null));
    assertTrue(view.generatedContent().contains("Sem registro no período."));
    assertThrows(ApiException.class, () -> service.create(
        doctor.getUser().getId(), patient.getId(),
        new TimelineReportDtos.CreateReportRequest(
            LocalDate.of(2026, 5, 1), LocalDate.of(2026, 4, 1))));
  }

  @Test
  void unlinkedDoctorCannotCreateOrReadReport() {
    Doctor other = doctor();
    when(doctorRepository.findByUserId(other.getUser().getId()))
        .thenReturn(Optional.of(other));
    when(patientRepository.findById(patient.getId())).thenReturn(Optional.of(patient));
    UUID reportId = UUID.randomUUID();
    when(reportRepository.findByIdAndDoctorId(reportId, other.getId()))
        .thenReturn(Optional.empty());

    ApiException create = assertThrows(ApiException.class, () -> service.create(
        other.getUser().getId(), patient.getId(),
        new TimelineReportDtos.CreateReportRequest(null, null)));
    ApiException read = assertThrows(ApiException.class,
        () -> service.get(other.getUser().getId(), reportId));
    assertEquals(403, create.getStatus().value());
    assertEquals(404, read.getStatus().value());
  }

  @Test
  void updateRequiresCurrentVersionAndRegenerateCreatesNewDraft() {
    stubDoctor();
    TimelineReport report = report();
    report.setVersion(2);
    when(reportRepository.findByIdAndDoctorId(report.getId(), doctor.getId()))
        .thenReturn(Optional.of(report));
    ApiException conflict = assertThrows(ApiException.class, () -> service.update(
        doctor.getUser().getId(), report.getId(),
        new TimelineReportDtos.UpdateReportRequest("Texto editado", 1L)));
    assertEquals(409, conflict.getStatus().value());

    when(reportRepository.saveAndFlush(report)).thenReturn(report);
    var updated = service.update(doctor.getUser().getId(), report.getId(),
        new TimelineReportDtos.UpdateReportRequest(" Texto editado ", 2L));
    assertEquals("Texto editado", updated.editedContent());
    assertTrue(updated.edited());

    when(patientRepository.findById(patient.getId())).thenReturn(Optional.of(patient));
    when(documentRepository.findTimelineDocuments(any(), any(), any(), any(), any()))
        .thenReturn(List.of());
    when(manualEventRepository.findTimelineEvents(any(), any(), any(), any(), any()))
        .thenReturn(List.of());
    when(reportRepository.saveAndFlush(any())).thenAnswer(invocation -> {
      TimelineReport regenerated = invocation.getArgument(0);
      if (regenerated.getId() == null) {
        regenerated.setId(UUID.randomUUID());
      }
      regenerated.setCreatedAt(Instant.now());
      regenerated.setUpdatedAt(Instant.now());
      return regenerated;
    });
    var regenerated = service.regenerate(doctor.getUser().getId(), report.getId());
    assertFalse(regenerated.id().equals(report.getId()));
    assertEquals("Texto editado", report.getEditedContent());
  }

  @Test
  void exportsValidPdfAndPngAndAuditsFormatOnly() {
    stubDoctor();
    TimelineReport report = report();
    when(reportRepository.findByIdAndDoctorId(report.getId(), doctor.getId()))
        .thenReturn(Optional.of(report));

    byte[] pdf = service.exportPdf(doctor.getUser().getId(), report.getId());
    byte[] png = service.exportPng(doctor.getUser().getId(), report.getId());

    assertTrue(new String(pdf, 0, 4, StandardCharsets.US_ASCII).equals("%PDF"));
    assertArrayEquals(new byte[] {(byte) 0x89, 'P', 'N', 'G'},
        Arrays.copyOf(png, 4));
    verify(auditService).registrar(any(), eq(doctor.getUser().getId()),
        eq("timeline_report.exported"), eq("timeline_report"),
        eq(report.getId().toString()), eq(patient), eq(java.util.Map.of("format", "pdf")),
        any());
    verify(auditService).registrar(any(), eq(doctor.getUser().getId()),
        eq("timeline_report.exported"), eq("timeline_report"),
        eq(report.getId().toString()), eq(patient), eq(java.util.Map.of("format", "png")),
        any());
  }

  @Test
  void controllerIsDoctorOnly() {
    PreAuthorize annotation = TimelineReportController.class.getAnnotation(PreAuthorize.class);
    assertEquals("hasRole('MEDICO')", annotation.value());
  }

  private TimelineReport report() {
    TimelineReport report = new TimelineReport();
    report.setId(UUID.randomUUID());
    report.setPatient(patient);
    report.setDoctor(doctor);
    report.setTitle("Relatório da linha do tempo");
    report.setGeneratedContent("Relatório da linha do tempo\n\n1. Identificação\nPaciente: Maria Silva\n");
    report.setEditedContent(report.getGeneratedContent());
    report.setSourceSnapshot("""
        {"patientName":"Maria Silva","periodStart":null,"periodEnd":null,
        "documentCount":0,"eventCount":1,"includedDocumentCount":0,
        "relevantDocumentCount":0,"items":[{"date":"2026-04-25",
        "label":"Quimioterapia","detail":"Ciclo 1","kind":"manual"}]}
        """);
    report.setCreatedAt(Instant.now());
    report.setUpdatedAt(Instant.now());
    return report;
  }

  private void stubDoctor() {
    when(doctorRepository.findByUserId(doctor.getUser().getId()))
        .thenReturn(Optional.of(doctor));
  }

  private Doctor doctor() {
    User user = new User();
    user.setId(UUID.randomUUID());
    user.setEmail("dra-" + UUID.randomUUID() + "@teste.br");
    Doctor result = new Doctor();
    result.setId(UUID.randomUUID());
    result.setUser(user);
    result.setNome("Dra. Teste");
    result.setCrm("123456");
    result.setCrmUf("BA");
    return result;
  }

  private Patient patient(Doctor owner) {
    Patient result = new Patient();
    result.setId(UUID.randomUUID());
    result.setDoctor(owner);
    result.setNome("Maria Silva");
    result.setDataNascimento(LocalDate.of(1978, 4, 12));
    result.setSexo(SexoPaciente.FEMININO);
    result.setTelefone("(71) 99999-0000");
    result.setCidade("Salvador");
    result.setDiagnosticoInformado("Câncer de mama");
    result.setDiagnosticoValidado("Carcinoma ductal");
    result.setTratamentoAtual("Quimioterapia adjuvante");
    return result;
  }

  private Document document(
      String title, DocumentCategory category, LocalDate date,
      boolean relevant, boolean includeInReport) {
    Document document = new Document();
    document.setId(UUID.randomUUID());
    document.setPatient(patient);
    document.setTitle(title);
    document.setCategory(category);
    document.setDocumentDate(date);
    document.setStatus(DocumentStatus.CONFIRMED);
    document.setDoctorRelevant(relevant);
    document.setIncludeInReport(includeInReport);
    document.setCreatedAt(Instant.parse("2026-04-10T12:00:00Z"));
    return document;
  }

  private ManualEvent event(ManualEventType type, LocalDate date, String title) {
    ManualEvent event = new ManualEvent();
    event.setId(UUID.randomUUID());
    event.setPatient(patient);
    event.setEventType(type);
    event.setEventDate(date);
    event.setTitle(title);
    event.setCreatedAt(Instant.parse("2026-04-25T12:00:00Z"));
    return event;
  }
}
