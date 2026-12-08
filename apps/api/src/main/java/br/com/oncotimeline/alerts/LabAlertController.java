package br.com.oncotimeline.alerts;

import br.com.oncotimeline.security.SecurityUtils;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Linked-doctor critical lab alerts (Phase 4, badge only; no push). */
@RestController
@RequestMapping("/doctor")
@PreAuthorize("hasRole('MEDICO')")
public class LabAlertController {

  private final LabAlertService labAlertService;

  public LabAlertController(LabAlertService labAlertService) {
    this.labAlertService = labAlertService;
  }

  @GetMapping("/patients/{patientId}/alerts")
  public ResponseEntity<LabAlertDtos.LabAlertList> listPatientAlerts(
      @PathVariable UUID patientId,
      @RequestParam(required = false) LabAlertStatus status) {
    return ResponseEntity.ok(labAlertService.listPatientAlerts(
        SecurityUtils.currentUserId(), patientId, status));
  }

  @PostMapping("/alerts/{alertId}/acknowledge")
  public ResponseEntity<LabAlertDtos.LabAlertView> acknowledge(@PathVariable UUID alertId) {
    return ResponseEntity.ok(
        labAlertService.acknowledge(SecurityUtils.currentUserId(), alertId));
  }

  @PostMapping("/alerts/{alertId}/resolve")
  public ResponseEntity<LabAlertDtos.LabAlertView> resolve(@PathVariable UUID alertId) {
    return ResponseEntity.ok(
        labAlertService.resolve(SecurityUtils.currentUserId(), alertId));
  }
}
