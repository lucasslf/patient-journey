package br.com.oncotimeline.timeline;

import br.com.oncotimeline.security.SecurityUtils;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Linked-doctor shared timeline and event complement API (US-13..US-15). */
@RestController
@RequestMapping("/doctor")
@PreAuthorize("hasRole('MEDICO')")
public class DoctorTimelineController {

  private final TimelineService timelineService;

  public DoctorTimelineController(TimelineService timelineService) {
    this.timelineService = timelineService;
  }

  @GetMapping("/patients/{patientId}/events")
  public ResponseEntity<TimelineDtos.ManualEventList> listPatientEvents(
      @PathVariable UUID patientId,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size) {
    return ResponseEntity.ok(timelineService.listDoctorEvents(
        SecurityUtils.currentUserId(), patientId, page, size));
  }

  @GetMapping("/patients/{patientId}/timeline")
  public ResponseEntity<TimelineDtos.TimelineList> patientTimeline(
      @PathVariable UUID patientId,
      @RequestParam(required = false) String type,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
      LocalDate fromDate,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
      LocalDate toDate,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size) {
    return ResponseEntity.ok(timelineService.doctorTimeline(
        SecurityUtils.currentUserId(), patientId, type, fromDate, toDate, page, size));
  }

  @PatchMapping("/events/{eventId}/complement")
  public ResponseEntity<TimelineDtos.ManualEventView> complementEvent(
      @PathVariable UUID eventId,
      @Valid @RequestBody TimelineDtos.DoctorComplementRequest request) {
    return ResponseEntity.ok(timelineService.complementDoctorEvent(
        SecurityUtils.currentUserId(), eventId, request));
  }
}
