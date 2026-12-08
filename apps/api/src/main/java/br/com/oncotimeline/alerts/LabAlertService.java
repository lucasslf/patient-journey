package br.com.oncotimeline.alerts;

import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.documents.CriticalLabAlertEvaluator;
import br.com.oncotimeline.documents.Document;
import br.com.oncotimeline.documents.DocumentStatus;
import br.com.oncotimeline.documents.LabResult;
import br.com.oncotimeline.documents.LabResultRepository;
import br.com.oncotimeline.domain.AtorTipo;
import br.com.oncotimeline.domain.AuditResultado;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.privacy.PatientAccessGuard;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Critical lab alerts (Phase 4, badge only).
 *
 * <p>Evaluation happens when extraction completes (worker) and is reconciled
 * again on patient confirmation/correction and doctor validation/correction,
 * so the badge is timely under light validation without becoming stale when
 * a value is corrected. The source state records whether the alert fired on
 * unconfirmed AI extraction. Acknowledging clears the badge; resolving is an
 * explicit doctor action; a correction to a non-critical value (or removal
 * of the result) auto-resolves. A newer normal document never silently
 * clears an older unacknowledged alert.
 *
 * <p>Audit metadata carries rule codes and lifecycle reasons only, never
 * clinical values.
 */
@Service
public class LabAlertService {

  private static final List<LabAlertStatus> OPEN_STATUSES =
      List.of(LabAlertStatus.ACTIVE, LabAlertStatus.ACKNOWLEDGED);

  private final LabAlertRepository labAlertRepository;
  private final LabResultRepository labResultRepository;
  private final DoctorRepository doctorRepository;
  private final PatientRepository patientRepository;
  private final PatientAccessGuard patientAccessGuard;
  private final AuditService auditService;

  public LabAlertService(
      LabAlertRepository labAlertRepository,
      LabResultRepository labResultRepository,
      DoctorRepository doctorRepository,
      PatientRepository patientRepository,
      PatientAccessGuard patientAccessGuard,
      AuditService auditService) {
    this.labAlertRepository = labAlertRepository;
    this.labResultRepository = labResultRepository;
    this.doctorRepository = doctorRepository;
    this.patientRepository = patientRepository;
    this.patientAccessGuard = patientAccessGuard;
    this.auditService = auditService;
  }

  /**
   * Reconciles open alerts for one extracted/confirmed document against its
   * current normalized lab results. Idempotent: the partial unique index on
   * (document, rule) for open alerts is the database backstop.
   */
  @Transactional
  public void reconcileDocument(Document document, AtorTipo actorType, UUID actorUserId) {
    if (document.getStatus() != DocumentStatus.EXTRACTED
        && document.getStatus() != DocumentStatus.CONFIRMED) {
      return;
    }
    // Discharge does not stop patient-owned processing or alert
    // reconciliation; it only makes alerts invisible to the doctor until a
    // same-doctor relink. Consent revocation/deletion still stops it.
    if (!patientAccessGuard.hasProcessingConsent(document.getPatient())) {
      return;
    }
    List<LabResult> labResults =
        labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId());
    Map<String, CandidateLabResult> candidates = new LinkedHashMap<>();
    for (LabResult result : labResults) {
      CriticalLabAlertEvaluator.evaluate(
              result.getParameterCode(),
              result.getParameterName(),
              result.getValueNumeric(),
              result.getComparator(),
              result.getUnit())
          .ifPresent(candidate -> candidates.put(
              candidate.ruleCode(), new CandidateLabResult(candidate, result)));
    }

    LabAlertSourceState sourceState = sourceState(document);
    List<LabAlert> openAlerts = labAlertRepository
        .findByDocumentIdAndStatusInOrderByCreatedAtDescIdDesc(document.getId(), OPEN_STATUSES);
    Map<String, LabAlert> openByRule = new LinkedHashMap<>();
    for (LabAlert alert : openAlerts) {
      openByRule.put(alert.getRuleCode(), alert);
    }

    for (CandidateLabResult candidate : candidates.values()) {
      LabAlert existing = openByRule.remove(candidate.candidate().ruleCode());
      if (existing == null) {
        LabAlert created = new LabAlert();
        created.setPatient(document.getPatient());
        created.setDoctor(document.getPatient().getDoctor());
        created.setDocument(document);
        applySnapshot(created, candidate, sourceState);
        created.setStatus(LabAlertStatus.ACTIVE);
        labAlertRepository.saveAndFlush(created);
        audit(actorType, actorUserId, "lab_alert.created", created,
            Map.of("ruleCode", created.getRuleCode()));
      } else if (applySnapshot(existing, candidate, sourceState)) {
        labAlertRepository.save(existing);
        audit(actorType, actorUserId, "lab_alert.updated", existing,
            Map.of("ruleCode", existing.getRuleCode()));
      }
    }

    for (LabAlert stale : openByRule.values()) {
      boolean resultStillPresent = labResults.stream()
          .anyMatch(result -> result.getParameterCode().equals(stale.getParameterCode()));
      stale.setStatus(LabAlertStatus.RESOLVED);
      stale.setResolvedAt(Instant.now());
      stale.setResolvedBy(null);
      stale.setResolutionReason(resultStillPresent
          ? LabAlertResolutionReason.CORRECTED_VALUE
          : LabAlertResolutionReason.RESULT_REMOVED);
      stale.setSourceState(sourceState);
      labAlertRepository.save(stale);
      audit(actorType, actorUserId, "lab_alert.auto_resolved", stale,
          Map.of(
              "ruleCode", stale.getRuleCode(),
              "reason", stale.getResolutionReason().getLabel()));
    }
  }

  @Transactional
  public LabAlertDtos.LabAlertList listPatientAlerts(
      UUID doctorUserId, UUID patientId, LabAlertStatus status) {
    Patient patient = findLinkedPatient(doctorUserId, patientId);
    List<LabAlertDtos.LabAlertView> alerts = labAlertRepository
        .findForPatient(patientId, status == null ? null : status.name(), PageRequest.of(0, 100))
        .stream()
        .map(LabAlertDtos.LabAlertView::of)
        .toList();
    long activeCount = labAlertRepository.countByPatientIdAndStatus(
        patientId, LabAlertStatus.ACTIVE);
    auditService.registrar(AtorTipo.MEDICO, doctorUserId, "lab_alert.list_read",
        "lab_alert", null, patient, Map.of("returned", alerts.size()), AuditResultado.OK);
    return new LabAlertDtos.LabAlertList(alerts, activeCount);
  }

  @Transactional(readOnly = true)
  public List<LabAlertDtos.LabAlertView> documentAlerts(UUID documentId) {
    return labAlertRepository.findByDocumentIdOrderByCreatedAtDescIdDesc(documentId, PageRequest.of(0, 100))
        .stream()
        .map(LabAlertDtos.LabAlertView::of)
        .toList();
  }

  @Transactional(readOnly = true)
  public long activeCountForPatient(UUID patientId) {
    return labAlertRepository.countByPatientIdAndStatus(patientId, LabAlertStatus.ACTIVE);
  }

  @Transactional(readOnly = true)
  public long activeCountForDocument(UUID documentId) {
    return labAlertRepository.countByDocumentIdAndStatus(documentId, LabAlertStatus.ACTIVE);
  }

  @Transactional
  public LabAlertDtos.LabAlertView acknowledge(UUID doctorUserId, UUID alertId) {
    Doctor doctor = findDoctor(doctorUserId);
    LabAlert alert = findLinkedAlert(doctor, alertId);
    if (alert.getStatus() == LabAlertStatus.RESOLVED) {
      throw new ApiException(HttpStatus.CONFLICT, "lab_alert_resolved",
          "Este alerta já foi resolvido.");
    }
    if (alert.getStatus() == LabAlertStatus.ACTIVE) {
      alert.setStatus(LabAlertStatus.ACKNOWLEDGED);
      alert.setAcknowledgedAt(Instant.now());
      alert.setAcknowledgedBy(doctor);
      labAlertRepository.save(alert);
      audit(AtorTipo.MEDICO, doctorUserId, "lab_alert.acknowledged", alert,
          Map.of("ruleCode", alert.getRuleCode()));
    }
    return LabAlertDtos.LabAlertView.of(alert);
  }

  @Transactional
  public LabAlertDtos.LabAlertView resolve(UUID doctorUserId, UUID alertId) {
    Doctor doctor = findDoctor(doctorUserId);
    LabAlert alert = findLinkedAlert(doctor, alertId);
    if (alert.getStatus() != LabAlertStatus.RESOLVED) {
      alert.setStatus(LabAlertStatus.RESOLVED);
      alert.setResolvedAt(Instant.now());
      alert.setResolvedBy(doctor);
      alert.setResolutionReason(LabAlertResolutionReason.DOCTOR_RESOLVED);
      labAlertRepository.save(alert);
      audit(AtorTipo.MEDICO, doctorUserId, "lab_alert.resolved", alert,
          Map.of("ruleCode", alert.getRuleCode()));
    }
    return LabAlertDtos.LabAlertView.of(alert);
  }

  private boolean applySnapshot(
      LabAlert alert, CandidateLabResult candidateLabResult, LabAlertSourceState sourceState) {
    CriticalLabAlertEvaluator.Candidate candidate = candidateLabResult.candidate();
    boolean changed =
        !Objects.equals(alert.getLabResult(), candidateLabResult.labResult())
            || !Objects.equals(alert.getParameterName(), candidate.parameterName())
            || alert.getValueNumeric() == null
            || alert.getValueNumeric().compareTo(candidate.valueNumeric()) != 0
            || !Objects.equals(alert.getComparator(), candidate.comparator())
            || !Objects.equals(alert.getUnit(), candidate.unit())
            || alert.getThresholdNumeric() == null
            || alert.getThresholdNumeric().compareTo(candidate.threshold()) != 0
            || alert.getSourceState() != sourceState;
    alert.setLabResult(candidateLabResult.labResult());
    alert.setRuleCode(candidate.ruleCode());
    alert.setParameterCode(candidate.parameterCode());
    alert.setParameterName(candidate.parameterName());
    alert.setValueNumeric(candidate.valueNumeric());
    alert.setComparator(candidate.comparator());
    alert.setUnit(candidate.unit());
    alert.setThresholdNumeric(candidate.threshold());
    alert.setSourceState(sourceState);
    return changed;
  }

  private LabAlertSourceState sourceState(Document document) {
    if (document.getDoctorValidatedAt() != null) {
      return LabAlertSourceState.DOCTOR_VALIDATED;
    }
    if (document.getPatientConfirmedAt() != null
        || document.getStatus() == DocumentStatus.CONFIRMED) {
      return LabAlertSourceState.PATIENT_CONFIRMED;
    }
    return LabAlertSourceState.EXTRACTED;
  }

  private Patient findLinkedPatient(UUID doctorUserId, UUID patientId) {
    Doctor doctor = findDoctor(doctorUserId);
    Patient patient = patientRepository.findById(patientId)
        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "patient_not_found",
            "Paciente não encontrado."));
    if (!patient.getDoctor().getId().equals(doctor.getId())) {
      throw accessDenied();
    }
    patientAccessGuard.requireDoctorAccess(patient);
    return patient;
  }

  private LabAlert findLinkedAlert(Doctor doctor, UUID alertId) {
    LabAlert alert = labAlertRepository.findById(alertId)
        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "lab_alert_not_found",
            "Alerta não encontrado."));
    if (!alert.getDoctor().getId().equals(doctor.getId())
        || !alert.getPatient().getDoctor().getId().equals(doctor.getId())) {
      throw accessDenied();
    }
    patientAccessGuard.requireDoctorAccess(alert.getPatient());
    return alert;
  }

  private Doctor findDoctor(UUID doctorUserId) {
    return doctorRepository.findByUserId(doctorUserId)
        .orElseThrow(() -> new IllegalStateException(
            "Doctor user without profile: " + doctorUserId));
  }

  private void audit(
      AtorTipo actorType, UUID actorUserId, String action, LabAlert alert,
      Map<String, Object> metadata) {
    auditService.registrar(actorType, actorUserId, action, "lab_alert",
        alert.getId().toString(), alert.getPatient(), metadata, AuditResultado.OK);
  }

  private ApiException accessDenied() {
    return new ApiException(HttpStatus.FORBIDDEN, "access_denied",
        "Você não tem acesso a este recurso.");
  }

  private record CandidateLabResult(
      CriticalLabAlertEvaluator.Candidate candidate,
      LabResult labResult) {
  }
}
