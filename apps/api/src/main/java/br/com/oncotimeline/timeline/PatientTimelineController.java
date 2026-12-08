package br.com.oncotimeline.timeline;

import br.com.oncotimeline.security.SecurityUtils;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Patient manual events and shared timeline (US-10..US-12). */
@RestController
@PreAuthorize("hasRole('PACIENTE')")
public class PatientTimelineController {

  private final TimelineService timelineService;

  public PatientTimelineController(TimelineService timelineService) {
    this.timelineService = timelineService;
  }

  @PostMapping("/events")
  public ResponseEntity<TimelineDtos.ManualEventView> createEvent(
      @Valid @RequestBody TimelineDtos.ManualEventRequest request) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(timelineService.createPatientEvent(SecurityUtils.currentUserId(), request));
  }

  @GetMapping("/events")
  public ResponseEntity<TimelineDtos.ManualEventList> listEvents(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size) {
    return ResponseEntity.ok(
        timelineService.listPatientEvents(SecurityUtils.currentUserId(), page, size));
  }

  @GetMapping("/events/{eventId}")
  public ResponseEntity<TimelineDtos.ManualEventView> getEvent(
      @PathVariable UUID eventId) {
    return ResponseEntity.ok(
        timelineService.getPatientEvent(SecurityUtils.currentUserId(), eventId));
  }

  @PatchMapping("/events/{eventId}")
  public ResponseEntity<TimelineDtos.ManualEventView> updateEvent(
      @PathVariable UUID eventId,
      @Valid @RequestBody TimelineDtos.ManualEventRequest request) {
    return ResponseEntity.ok(timelineService.updatePatientEvent(
        SecurityUtils.currentUserId(), eventId, request));
  }

  @DeleteMapping("/events/{eventId}")
  public ResponseEntity<Void> deleteEvent(@PathVariable UUID eventId) {
    timelineService.deletePatientEvent(SecurityUtils.currentUserId(), eventId);
    return ResponseEntity.noContent().build();
  }

  @GetMapping("/timeline")
  public ResponseEntity<TimelineDtos.TimelineList> timeline(
      @RequestParam(required = false) String type,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
      LocalDate fromDate,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
      LocalDate toDate,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size) {
    return ResponseEntity.ok(timelineService.patientTimeline(
        SecurityUtils.currentUserId(), type, fromDate, toDate, page, size));
  }
}
