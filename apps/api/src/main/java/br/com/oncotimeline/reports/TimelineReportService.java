package br.com.oncotimeline.reports;

import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.documents.Document;
import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.DocumentRepository;
import br.com.oncotimeline.documents.LabResult;
import br.com.oncotimeline.documents.LabResultRepository;
import br.com.oncotimeline.domain.AtorTipo;
import br.com.oncotimeline.domain.AuditResultado;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.privacy.PatientAccessGuard;
import br.com.oncotimeline.timeline.ManualEvent;
import br.com.oncotimeline.timeline.ManualEventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Doctor-only timeline reports. Exports are generated and streamed on demand;
 * no PDF/PNG copy is stored in the reports bucket in this slice, avoiding a
 * second PHI copy and retention/versioning surface. Audit metadata contains
 * counts/format only, never report text or clinical values.
 */
@Service
public class TimelineReportService {

  static final int MAX_SOURCE_ITEMS = 1000;
  private static final ZoneId BRAZIL_ZONE = ZoneId.of("America/Sao_Paulo");
  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

  private final DoctorRepository doctorRepository;
  private final PatientRepository patientRepository;
  private final DocumentRepository documentRepository;
  private final ManualEventRepository manualEventRepository;
  private final LabResultRepository labResultRepository;
  private final TimelineReportRepository reportRepository;
  private final TimelineReportGenerator generator;
  private final TimelineImageRenderer imageRenderer;
  private final TimelinePdfRenderer pdfRenderer;
  private final PatientAccessGuard patientAccessGuard;
  private final AuditService auditService;
  private final ObjectMapper objectMapper;

  @PersistenceContext
  private EntityManager entityManager;

  public TimelineReportService(
      DoctorRepository doctorRepository,
      PatientRepository patientRepository,
      DocumentRepository documentRepository,
      ManualEventRepository manualEventRepository,
      LabResultRepository labResultRepository,
      TimelineReportRepository reportRepository,
      TimelineReportGenerator generator,
      TimelineImageRenderer imageRenderer,
      TimelinePdfRenderer pdfRenderer,
      PatientAccessGuard patientAccessGuard,
      AuditService auditService,
      ObjectMapper objectMapper) {
    this.doctorRepository = doctorRepository;
    this.patientRepository = patientRepository;
    this.documentRepository = documentRepository;
    this.manualEventRepository = manualEventRepository;
    this.labResultRepository = labResultRepository;
    this.reportRepository = reportRepository;
    this.generator = generator;
    this.imageRenderer = imageRenderer;
    this.pdfRenderer = pdfRenderer;
    this.patientAccessGuard = patientAccessGuard;
    this.auditService = auditService;
    this.objectMapper = objectMapper;
  }

  @Transactional
  public TimelineReportDtos.ReportView create(
      UUID doctorUserId, UUID patientId, TimelineReportDtos.CreateReportRequest request) {
    validatePeriod(request.periodStart(), request.periodEnd());
    Doctor doctor = findDoctor(doctorUserId);
    Patient patient = findLinkedPatient(doctor, patientId);
    List<Document> documents = documentRepository.findTimelineDocuments(
        patientId, null, request.periodStart(), request.periodEnd(),
        PageRequest.of(0, MAX_SOURCE_ITEMS + 1));
    List<ManualEvent> events = manualEventRepository.findTimelineEvents(
        patientId, null, request.periodStart(), request.periodEnd(),
        PageRequest.of(0, MAX_SOURCE_ITEMS + 1));
    if (documents.size() > MAX_SOURCE_ITEMS || events.size() > MAX_SOURCE_ITEMS
        || documents.size() + events.size() > MAX_SOURCE_ITEMS) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "report_period_too_large",
          "Há registros demais neste período. Selecione um período menor para gerar o relatório.");
    }
    Map<UUID, List<LabResult>> labResults = labResults(documents);
    TimelineReportGenerator.Generated generated = generator.generate(
        patient, request.periodStart(), request.periodEnd(), documents, events, labResults);
    if (generated.content().length() > 190_000) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "report_period_too_large",
          "O rascunho ficou grande demais. Selecione um período menor ou marque menos exames para detalhar.");
    }

    TimelineReport report = new TimelineReport();
    report.setPatient(patient);
    report.setDoctor(doctor);
    report.setPeriodStart(request.periodStart());
    report.setPeriodEnd(request.periodEnd());
    report.setTitle("Relatório da linha do tempo — "
        + DATE.format(LocalDate.now(BRAZIL_ZONE)));
    report.setGeneratedContent(generated.content());
    report.setEditedContent(generated.content());
    report.setSourceSnapshot(toJson(generated.snapshot()));
    TimelineReport saved = reportRepository.saveAndFlush(report);
    audit(doctorUserId, "timeline_report.created", saved, Map.of(
        "documentCount", documents.size(), "eventCount", events.size(),
        "hasPeriodStart", request.periodStart() != null,
        "hasPeriodEnd", request.periodEnd() != null));
    return view(saved);
  }

  @Transactional(readOnly = true)
  public TimelineReportDtos.ReportList listForPatient(UUID doctorUserId, UUID patientId) {
    Doctor doctor = findDoctor(doctorUserId);
    findLinkedPatient(doctor, patientId);
    List<TimelineReportDtos.ReportSummary> reports = reportRepository
        .findByPatientIdAndDoctorIdOrderByCreatedAtDescIdDesc(
            patientId, doctor.getId(), PageRequest.of(0, 100))
        .stream().map(TimelineReportDtos.ReportSummary::of).toList();
    return new TimelineReportDtos.ReportList(
        reports, reportRepository.countByPatientIdAndDoctorId(patientId, doctor.getId()));
  }

  @Transactional(readOnly = true)
  public TimelineReportDtos.ReportList listRecent(UUID doctorUserId) {
    Doctor doctor = findDoctor(doctorUserId);
    List<TimelineReportDtos.ReportSummary> reports = reportRepository
        .findRecentAccessibleByDoctorId(doctor.getId(), PageRequest.of(0, 20))
        .stream().map(TimelineReportDtos.ReportSummary::of).toList();
    return new TimelineReportDtos.ReportList(
        reports, reportRepository.countAccessibleByDoctorId(doctor.getId()));
  }

  @Transactional(readOnly = true)
  public TimelineReportDtos.ReportView get(UUID doctorUserId, UUID reportId) {
    return view(findReport(doctorUserId, reportId));
  }

  @Transactional
  public TimelineReportDtos.ReportView update(
      UUID doctorUserId, UUID reportId, TimelineReportDtos.UpdateReportRequest request) {
    TimelineReport report = findReport(doctorUserId, reportId);
    if (report.getVersion() != request.version()) {
      throw conflict();
    }
    report.setEditedContent(request.editedContent().trim());
    try {
      TimelineReport saved = reportRepository.saveAndFlush(report);
      audit(doctorUserId, "timeline_report.updated", saved,
          Map.of("edited", !saved.getEditedContent().equals(saved.getGeneratedContent())));
      return view(saved);
    } catch (ObjectOptimisticLockingFailureException exception) {
      throw conflict();
    }
  }

  /** Regeneration is explicit and creates a new draft; edits are never overwritten. */
  @Transactional
  public TimelineReportDtos.ReportView regenerate(UUID doctorUserId, UUID reportId) {
    TimelineReport existing = findReport(doctorUserId, reportId);
    return create(doctorUserId, existing.getPatient().getId(),
        new TimelineReportDtos.CreateReportRequest(
            existing.getPeriodStart(), existing.getPeriodEnd()));
  }

  @Transactional
  public byte[] exportPdf(UUID doctorUserId, UUID reportId) {
    TimelineReport report = findReport(doctorUserId, reportId);
    byte[] png = imageRenderer.render(snapshot(report));
    byte[] pdf = pdfRenderer.render(report.getEditedContent(), png);
    recheckAccess(report);
    audit(doctorUserId, "timeline_report.exported", report, Map.of("format", "pdf"));
    return pdf;
  }

  @Transactional
  public byte[] exportPng(UUID doctorUserId, UUID reportId) {
    TimelineReport report = findReport(doctorUserId, reportId);
    byte[] png = imageRenderer.render(snapshot(report));
    recheckAccess(report);
    audit(doctorUserId, "timeline_report.exported", report, Map.of("format", "png"));
    return png;
  }

  /** M13 TOCTOU: re-read patient row after rendering, before bytes leave. */
  private void recheckAccess(TimelineReport report) {
    entityManager.refresh(report.getPatient());
    patientAccessGuard.requireDoctorAccess(report.getPatient());
  }

  private Map<UUID, List<LabResult>> labResults(List<Document> documents) {
    if (documents.isEmpty()) {
      return Map.of();
    }
    // Only pathology/biomarker and marked imaging/lab documents are detailed;
    // fetching every lab result in a large period would waste heap.
    List<UUID> ids = documents.stream()
        .filter(document -> document.getCategory() != null
            && (document.getCategory() == DocumentCategory.PATHOLOGY
                || document.getCategory() == DocumentCategory.IMMUNOHISTOCHEMISTRY
                || document.getCategory() == DocumentCategory.MOLECULAR_TEST
                || document.isDoctorRelevant() || document.isIncludeInReport()))
        .map(Document::getId).toList();
    if (ids.isEmpty()) {
      return Map.of();
    }
    return labResultRepository.findByDocumentIdIn(ids).stream()
        .sorted(Comparator.comparing(LabResult::getParameterName)
            .thenComparing(LabResult::getId))
        .collect(Collectors.groupingBy(result -> result.getDocument().getId()));
  }

  private TimelineReportDtos.ReportView view(TimelineReport report) {
    ReportSnapshot snapshot = snapshot(report);
    return new TimelineReportDtos.ReportView(
        report.getId(), report.getPatient().getId(), report.getPatient().getNome(),
        report.getTitle(), report.getPeriodStart(), report.getPeriodEnd(),
        report.getGeneratedContent(), report.getEditedContent(),
        !report.getEditedContent().equals(report.getGeneratedContent()),
        snapshot.documentCount(), snapshot.eventCount(),
        snapshot.includedDocumentCount(), snapshot.relevantDocumentCount(),
        report.getVersion(), report.getCreatedAt(), report.getUpdatedAt());
  }

  private ReportSnapshot snapshot(TimelineReport report) {
    try {
      ReportSnapshot snapshot = objectMapper.readValue(
          report.getSourceSnapshot(), ReportSnapshot.class);
      return snapshot.items() == null
          ? new ReportSnapshot(snapshot.patientName(), snapshot.periodStart(),
              snapshot.periodEnd(), snapshot.documentCount(), snapshot.eventCount(),
              snapshot.includedDocumentCount(), snapshot.relevantDocumentCount(), List.of())
          : snapshot;
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Invalid report source snapshot", exception);
    }
  }

  private String toJson(ReportSnapshot snapshot) {
    try {
      return objectMapper.writeValueAsString(snapshot);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Could not store report source snapshot", exception);
    }
  }

  private TimelineReport findReport(UUID doctorUserId, UUID reportId) {
    Doctor doctor = findDoctor(doctorUserId);
    TimelineReport report = reportRepository.findByIdAndDoctorId(reportId, doctor.getId())
        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "report_not_found",
            "Relatório não encontrado."));
    patientAccessGuard.requireDoctorAccess(report.getPatient());
    return report;
  }

  private Patient findLinkedPatient(Doctor doctor, UUID patientId) {
    Patient patient = patientRepository.findById(patientId)
        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "patient_not_found",
            "Paciente não encontrado."));
    if (!patient.getDoctor().getId().equals(doctor.getId())) {
      throw ApiException.acessoNegado();
    }
    patientAccessGuard.requireDoctorAccess(patient);
    return patient;
  }

  private Doctor findDoctor(UUID doctorUserId) {
    return doctorRepository.findByUserId(doctorUserId)
        .orElseThrow(() -> new IllegalStateException(
            "Doctor user without profile: " + doctorUserId));
  }

  private void validatePeriod(LocalDate start, LocalDate end) {
    if (start != null && end != null && start.isAfter(end)) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_date_range",
          "O período informado é inválido.");
    }
    for (LocalDate date : new LocalDate[] {start, end}) {
      if (date != null && (date.getYear() < 1900 || date.getYear() > 2100)) {
        throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_date_range",
            "O período informado é inválido.");
      }
    }
  }

  private ApiException conflict() {
    return new ApiException(HttpStatus.CONFLICT, "report_version_conflict",
        "Este rascunho foi alterado em outra tela. Reabra o relatório antes de salvar.");
  }

  private void audit(
      UUID doctorUserId, String action, TimelineReport report,
      Map<String, Object> metadata) {
    auditService.registrar(AtorTipo.MEDICO, doctorUserId, action,
        "timeline_report", report.getId().toString(), report.getPatient(),
        metadata, AuditResultado.OK);
  }
}
