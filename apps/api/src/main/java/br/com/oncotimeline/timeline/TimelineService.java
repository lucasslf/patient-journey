package br.com.oncotimeline.timeline;

import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.DocumentRepository;
import br.com.oncotimeline.domain.AtorTipo;
import br.com.oncotimeline.domain.AuditResultado;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.privacy.PatientAccessGuard;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manual events and the shared timeline (Epic 3).
 *
 * <p>Patient and linked doctor receive the same timeline item shape and
 * ordering. Audit metadata contains only action/field names and counts, never
 * event titles or doctor-complement free text.
 */
@Service
public class TimelineService {

  private static final LocalDate MIN_EVENT_DATE = LocalDate.of(1900, 1, 1);
  private static final LocalDate MAX_EVENT_DATE = LocalDate.of(2100, 12, 31);
  private static final int MAX_PAGE = 1000;

  private final ManualEventRepository manualEventRepository;
  private final DocumentRepository documentRepository;
  private final PatientRepository patientRepository;
  private final DoctorRepository doctorRepository;
  private final PatientAccessGuard patientAccessGuard;
  private final AuditService auditService;

  public TimelineService(
      ManualEventRepository manualEventRepository,
      DocumentRepository documentRepository,
      PatientRepository patientRepository,
      DoctorRepository doctorRepository,
      PatientAccessGuard patientAccessGuard,
      AuditService auditService) {
    this.manualEventRepository = manualEventRepository;
    this.documentRepository = documentRepository;
    this.patientRepository = patientRepository;
    this.doctorRepository = doctorRepository;
    this.patientAccessGuard = patientAccessGuard;
    this.auditService = auditService;
  }

  @Transactional
  public TimelineDtos.ManualEventView createPatientEvent(
      UUID patientUserId, TimelineDtos.ManualEventRequest request) {
    Patient patient = findPatient(patientUserId);
    validateEventDate(request.eventDate());
    ManualEvent event = new ManualEvent();
    event.setPatient(patient);
    event.setEventType(request.eventType());
    event.setEventDate(request.eventDate());
    event.setTitle(cleanOptional(request.title()));
    ManualEvent saved = manualEventRepository.saveAndFlush(event);
    audit(AtorTipo.PACIENTE, patientUserId, "manual_event.created", saved, Map.of());
    return TimelineDtos.ManualEventView.of(saved);
  }

  @Transactional
  public TimelineDtos.ManualEventList listPatientEvents(
      UUID patientUserId, int page, int size) {
    Patient patient = findPatient(patientUserId);
    TimelineDtos.ManualEventList result = listEvents(patient, page, size);
    auditList(AtorTipo.PACIENTE, patientUserId, "manual_event.list_read", patient,
        result.events().size());
    return result;
  }

  @Transactional
  public TimelineDtos.ManualEventView getPatientEvent(UUID patientUserId, UUID eventId) {
    Patient patient = findPatient(patientUserId);
    ManualEvent event = findPatientEvent(patient, eventId);
    audit(AtorTipo.PACIENTE, patientUserId, "manual_event.read", event, Map.of());
    return TimelineDtos.ManualEventView.of(event);
  }

  @Transactional
  public TimelineDtos.ManualEventView updatePatientEvent(
      UUID patientUserId, UUID eventId, TimelineDtos.ManualEventRequest request) {
    Patient patient = findPatient(patientUserId);
    ManualEvent event = findPatientEvent(patient, eventId);
    validateEventDate(request.eventDate());
    List<String> changed = new ArrayList<>();
    boolean identityChanged = event.getEventType() != request.eventType()
        || !event.getEventDate().equals(request.eventDate());
    if (event.getEventType() != request.eventType()) {
      event.setEventType(request.eventType());
      changed.add("eventType");
    }
    if (!event.getEventDate().equals(request.eventDate())) {
      event.setEventDate(request.eventDate());
      changed.add("eventDate");
    }
    String title = cleanOptional(request.title());
    if (!java.util.Objects.equals(event.getTitle(), title)) {
      event.setTitle(title);
      changed.add("title");
    }
    if (identityChanged && event.getDoctorComplement() != null) {
      // A complement describes the event as recorded. If the patient changes
      // what/when the event is, keeping the old detail could misdescribe it.
      event.setDoctorComplement(null);
      event.setDoctorComplementedAt(null);
      event.setDoctorComplementedBy(null);
      changed.add("doctorComplementCleared");
    }
    ManualEvent saved = manualEventRepository.saveAndFlush(event);
    audit(AtorTipo.PACIENTE, patientUserId, "manual_event.updated", saved,
        Map.of("changedFields", changed));
    return TimelineDtos.ManualEventView.of(saved);
  }

  @Transactional
  public void deletePatientEvent(UUID patientUserId, UUID eventId) {
    Patient patient = findPatient(patientUserId);
    ManualEvent event = findPatientEvent(patient, eventId);
    manualEventRepository.delete(event);
    manualEventRepository.flush();
    audit(AtorTipo.PACIENTE, patientUserId, "manual_event.deleted", event, Map.of());
  }

  @Transactional
  public TimelineDtos.TimelineList patientTimeline(
      UUID patientUserId, String type, LocalDate fromDate, LocalDate toDate,
      int page, int size) {
    Patient patient = findPatient(patientUserId);
    TimelineDtos.TimelineList result = timeline(patient, type, fromDate, toDate, page, size);
    auditList(AtorTipo.PACIENTE, patientUserId, "timeline.read", patient,
        result.items().size());
    return result;
  }

  @Transactional
  public TimelineDtos.ManualEventList listDoctorEvents(
      UUID doctorUserId, UUID patientId, int page, int size) {
    Patient patient = findLinkedPatient(doctorUserId, patientId);
    TimelineDtos.ManualEventList result = listEvents(patient, page, size);
    auditList(AtorTipo.MEDICO, doctorUserId, "manual_event.list_read", patient,
        result.events().size());
    return result;
  }

  @Transactional
  public TimelineDtos.TimelineList doctorTimeline(
      UUID doctorUserId, UUID patientId, String type, LocalDate fromDate, LocalDate toDate,
      int page, int size) {
    Patient patient = findLinkedPatient(doctorUserId, patientId);
    TimelineDtos.TimelineList result = timeline(patient, type, fromDate, toDate, page, size);
    auditList(AtorTipo.MEDICO, doctorUserId, "timeline.read", patient,
        result.items().size());
    return result;
  }

  @Transactional
  public TimelineDtos.ManualEventView complementDoctorEvent(
      UUID doctorUserId, UUID eventId, TimelineDtos.DoctorComplementRequest request) {
    Doctor doctor = findDoctor(doctorUserId);
    ManualEvent event = manualEventRepository.findById(eventId)
        .orElseThrow(this::eventNotFound);
    requireLinkedDoctor(doctor, event.getPatient());
    String detail = cleanOptional(request.detail());
    event.setDoctorComplement(detail);
    event.setDoctorComplementedAt(detail == null ? null : Instant.now());
    event.setDoctorComplementedBy(detail == null ? null : doctor);
    ManualEvent saved = manualEventRepository.saveAndFlush(event);
    audit(AtorTipo.MEDICO, doctorUserId, "manual_event.doctor_complemented", saved,
        Map.of("changedFields", List.of("doctorComplement")));
    return TimelineDtos.ManualEventView.of(saved);
  }

  private TimelineDtos.ManualEventList listEvents(Patient patient, int page, int size) {
    validatePagination(page, size);
    Page<ManualEvent> result = manualEventRepository
        .findByPatientIdOrderByEventDateAscCreatedAtAscIdAsc(
            patient.getId(), PageRequest.of(page, size));
    return new TimelineDtos.ManualEventList(
        result.getContent().stream().map(TimelineDtos.ManualEventView::of).toList(),
        result.getTotalElements(), page, size);
  }

  private TimelineDtos.TimelineList timeline(
      Patient patient, String type, LocalDate fromDate, LocalDate toDate, int page, int size) {
    validatePagination(page, size);
    if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_date_range",
          "O período informado é inválido.");
    }
    TimelineFilter filter = TimelineFilter.parse(type);
    // Fetching the first (page+1)*size rows from each source is sufficient to
    // build the requested merged page, while keeping memory bounded by the
    // validated page/size limits. Counts come from separate count queries.
    int fetchLimit = Math.multiplyExact(page + 1, size);
    PageRequest firstRows = PageRequest.of(0, fetchLimit);

    List<TimelineDtos.TimelineItem> items = new ArrayList<>();
    long total = 0;
    if (filter.includesEvents()) {
      String eventType = filter.eventType() == null ? null : filter.eventType().name();
      total += manualEventRepository.countTimelineEvents(
          patient.getId(), eventType, fromDate, toDate);
      manualEventRepository.findTimelineEvents(
              patient.getId(), eventType, fromDate, toDate, firstRows)
          .forEach(event -> items.add(TimelineDtos.TimelineItem.of(event)));
    }
    if (filter.includesDocuments()) {
      String category = filter.documentCategoryName();
      total += documentRepository.countTimelineDocuments(
          patient.getId(), category, fromDate, toDate);
      documentRepository.findTimelineDocuments(
              patient.getId(), category, fromDate, toDate, firstRows)
          .forEach(document -> items.add(TimelineDtos.TimelineItem.of(document)));
    }

    items.sort(Comparator
        .comparing(TimelineDtos.TimelineItem::date)
        .thenComparing(TimelineDtos.TimelineItem::createdAt,
            Comparator.nullsLast(Comparator.naturalOrder()))
        .thenComparing(item -> item.origin())
        .thenComparing(item -> item.id().toString()));
    int fromIndex = Math.min(page * size, items.size());
    int toIndex = Math.min(fromIndex + size, items.size());
    return new TimelineDtos.TimelineList(
        List.copyOf(items.subList(fromIndex, toIndex)), total, page, size);
  }

  private record TimelineFilter(
      ManualEventType eventType,
      DocumentCategory documentCategory,
      boolean unclassifiedDocument,
      boolean all) {

    static TimelineFilter parse(String type) {
      if (type == null || type.isBlank()) {
        return new TimelineFilter(null, null, false, true);
      }
      String clean = type.trim();
      ManualEventType eventType = ManualEventType.fromLabelOrNull(clean);
      if (eventType != null) {
        return new TimelineFilter(eventType, null, false, false);
      }
      if ("document".equals(clean)) {
        return new TimelineFilter(null, null, true, false);
      }
      for (DocumentCategory category : DocumentCategory.values()) {
        if (category.getLabel().equals(clean)) {
          return new TimelineFilter(null, category, false, false);
        }
      }
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_timeline_type",
          "Informe um tipo válido para filtrar a linha do tempo.");
    }

    boolean includesEvents() {
      return all || eventType != null;
    }

    boolean includesDocuments() {
      return all || documentCategory != null || unclassifiedDocument;
    }

    String documentCategoryName() {
      if (unclassifiedDocument) {
        return "UNCLASSIFIED";
      }
      return documentCategory == null ? null : documentCategory.name();
    }
  }

  private void validatePagination(int page, int size) {
    if (page < 0 || page > MAX_PAGE || size < 1 || size > 100) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_pagination",
          "Informe uma paginação válida.");
    }
  }

  private void validateEventDate(LocalDate eventDate) {
    if (eventDate == null || eventDate.isBefore(MIN_EVENT_DATE)
        || eventDate.isAfter(MAX_EVENT_DATE)) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid_event_date",
          "Informe uma data válida para o evento.");
    }
  }

  private String cleanOptional(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    return value.trim();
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

  private Patient findLinkedPatient(UUID doctorUserId, UUID patientId) {
    Doctor doctor = findDoctor(doctorUserId);
    Patient patient = patientRepository.findById(patientId)
        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "patient_not_found",
            "Paciente não encontrado."));
    requireLinkedDoctor(doctor, patient);
    return patient;
  }

  private ManualEvent findPatientEvent(Patient patient, UUID eventId) {
    ManualEvent event = manualEventRepository.findById(eventId)
        .orElseThrow(this::eventNotFound);
    if (!event.getPatient().getId().equals(patient.getId())) {
      throw accessDenied();
    }
    return event;
  }

  private void requireLinkedDoctor(Doctor doctor, Patient patient) {
    if (!patient.getDoctor().getId().equals(doctor.getId())) {
      throw accessDenied();
    }
    patientAccessGuard.requireDoctorAccess(patient);
  }

  private void audit(
      AtorTipo actorType, UUID actorUserId, String action, ManualEvent event,
      Map<String, Object> metadata) {
    auditService.registrar(actorType, actorUserId, action, "manual_event",
        event.getId().toString(), event.getPatient(), metadata, AuditResultado.OK);
  }

  private void auditList(
      AtorTipo actorType, UUID actorUserId, String action, Patient patient, int returned) {
    String resourceType = action.startsWith("timeline") ? "timeline" : "manual_event";
    auditService.registrar(actorType, actorUserId, action, resourceType,
        null, patient, Map.of("returned", returned), AuditResultado.OK);
  }

  private ApiException eventNotFound() {
    return new ApiException(HttpStatus.NOT_FOUND, "manual_event_not_found",
        "Evento não encontrado.");
  }

  private ApiException accessDenied() {
    return new ApiException(HttpStatus.FORBIDDEN, "access_denied",
        "Você não tem acesso a este recurso.");
  }
}
