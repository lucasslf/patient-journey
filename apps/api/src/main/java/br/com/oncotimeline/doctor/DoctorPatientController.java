package br.com.oncotimeline.doctor;

import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.DocumentStatus;
import br.com.oncotimeline.security.SecurityUtils;
import br.com.oncotimeline.timeline.ManualEventType;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Linked-doctor dashboard, clinical profile, and search API (Phase 3). */
@RestController
@RequestMapping("/doctor")
@PreAuthorize("hasRole('MEDICO')")
public class DoctorPatientController {

  private final DoctorPatientService doctorPatientService;

  public DoctorPatientController(DoctorPatientService doctorPatientService) {
    this.doctorPatientService = doctorPatientService;
  }

  @GetMapping("/patients")
  public ResponseEntity<DoctorDtos.PatientList> listPatients(
      @RequestParam(required = false) String query,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size) {
    return ResponseEntity.ok(doctorPatientService.listPatients(
        SecurityUtils.currentUserId(), query, page, size));
  }

  @GetMapping("/patients/{patientId}")
  public ResponseEntity<DoctorDtos.ClinicalProfile> clinicalProfile(
      @PathVariable UUID patientId) {
    return ResponseEntity.ok(doctorPatientService.getClinicalProfile(
        SecurityUtils.currentUserId(), patientId));
  }

  @PatchMapping("/patients/{patientId}/clinical-profile")
  public ResponseEntity<DoctorDtos.ClinicalProfile> updateClinicalProfile(
      @PathVariable UUID patientId,
      @Valid @RequestBody DoctorDtos.UpdateClinicalProfileRequest request) {
    return ResponseEntity.ok(doctorPatientService.updateClinicalProfile(
        SecurityUtils.currentUserId(), patientId, request));
  }

  @PostMapping("/patients/{patientId}/discharge")
  public ResponseEntity<DoctorDtos.PatientSummary> dischargePatient(
      @PathVariable UUID patientId,
      @Valid @RequestBody DoctorDtos.LinkChangeRequest request) {
    return ResponseEntity.ok(doctorPatientService.dischargePatient(
        SecurityUtils.currentUserId(), patientId, request));
  }

  @PostMapping("/patients/{patientId}/relink")
  public ResponseEntity<DoctorDtos.PatientSummary> relinkPatient(
      @PathVariable UUID patientId,
      @Valid @RequestBody DoctorDtos.LinkChangeRequest request) {
    return ResponseEntity.ok(doctorPatientService.relinkPatient(
        SecurityUtils.currentUserId(), patientId, request));
  }

  @GetMapping("/search")
  public ResponseEntity<DoctorDtos.SearchResult> search(
      @RequestParam(required = false) UUID patientId,
      @RequestParam(required = false) String query,
      @RequestParam(required = false) DocumentCategory category,
      @RequestParam(required = false) DocumentStatus status,
      @RequestParam(required = false) ManualEventType eventType,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
      LocalDate fromDate,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
      LocalDate toDate,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size) {
    return ResponseEntity.ok(doctorPatientService.search(
        SecurityUtils.currentUserId(), patientId, query, category, status, eventType,
        fromDate, toDate, page, size));
  }
}
