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
 * explicit doctor action. Lifecycle (adversarial M5/M6/M9): a resolved alert
 * does not resurrect on routine re-validate — only a materially worse value
 * (at least 20% below the resolved snapshot; all rules are low thresholds)
 * reopens; an acknowledged alert worsening by the same margin re-badges; a
 * patient correction of an unseen ACTIVE alert keeps the badge flagged
 * needs-doctor-review instead of silently resolving; duplicate uploads of
 * the same exam and stale criticals superseded by a newer normal result do
 * not fresh-badge. A newer normal document never silently clears an older
 * unacknowledged alert.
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
    reconcileDocument(document, actorType, actorUserId, true);
  }

  /**
   * @param labsReviewed false when confirm/validate carried {@code
   *     labResults:null}: the source-state label must not upgrade to
   *     patient-confirmed/doctor-validated for labs nobody reviewed (M7).
   */
  @Transactional
  public void reconcileDocument(
      Document document, AtorTipo actorType, UUID actorUserId, boolean labsReviewed) {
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

    LabAlertSourceState sourceState = labsReviewed ? sourceState(document)
        : LabAlertSourceState.EXTRACTED;
    List<LabAlert> openAlerts = labAlertRepository
        .findByDocumentIdAndStatusInOrderByCreatedAtDescIdDesc(document.getId(), OPEN_STATUSES);
    Map<String, LabAlert> openByRule = new LinkedHashMap<>();
    for (LabAlert alert : openAlerts) {
      openByRule.put(alert.getRuleCode(), alert);
    }

    for (CandidateLabResult candidate : candidates.values()) {
      LabAlert existing = openByRule.remove(candidate.candidate().ruleCode());
      if (existing == null) {
        if (suppressCreation(document, candidate)) {
          continue;
        }
        LabAlert created = new LabAlert();
        created.setPatient(document.getPatient());
        created.setDoctor(document.getPatient().getDoctor());
        created.setDocument(document);
        applySnapshot(created, candidate, sourceState, document, labsReviewed);
        created.setStatus(LabAlertStatus.ACTIVE);
        labAlertRepository.saveAndFlush(created);
        audit(actorType, actorUserId, "lab_alert.created", created,
            Map.of("ruleCode", created.getRuleCode()));
      } else {
        java.math.BigDecimal previousValue = existing.getValueNumeric();
        boolean wasAcknowledged = existing.getStatus() == LabAlertStatus.ACKNOWLEDGED;
        boolean unseen = existing.getStatus() == LabAlertStatus.ACTIVE
            && existing.getAcknowledgedAt() == null;
        boolean changed = applySnapshot(existing, candidate, sourceState, document, labsReviewed);
        boolean valueChanged = previousValue == null
            || previousValue.compareTo(candidate.candidate().valueNumeric()) != 0;
        if (wasAcknowledged && materiallyWorse(previousValue, candidate.candidate().valueNumeric())) {
          // M5: acknowledged worsening re-badges.
          existing.setStatus(LabAlertStatus.ACTIVE);
          existing.setAcknowledgedAt(null);
          existing.setAcknowledgedBy(null);
          changed = true;
          audit(actorType, actorUserId, "lab_alert.reactivated", existing,
              Map.of("ruleCode", existing.getRuleCode(), "reason", "worsened"));
        } else if (actorType == AtorTipo.PACIENTE && unseen && valueChanged) {
          // M6: patient changed an unseen critical value; doctor must see it.
          existing.setNeedsDoctorReview(true);
          existing.setReviewReason("patient_corrected_unseen");
          changed = true;
        } else if (actorType == AtorTipo.MEDICO && existing.isNeedsDoctorReview()) {
          existing.setNeedsDoctorReview(false);
          existing.setReviewReason(null);
          changed = true;
        }
        if (changed) {
          labAlertRepository.save(existing);
          audit(actorType, actorUserId, "lab_alert.updated", existing,
              Map.of("ruleCode", existing.getRuleCode()));
        }
      }
    }

    for (LabAlert stale : openByRule.values()) {
      boolean resultStillPresent = labResults.stream()
          .anyMatch(result -> result.getParameterCode().equals(stale.getParameterCode()));
      boolean unseen = stale.getStatus() == LabAlertStatus.ACTIVE
          && stale.getAcknowledgedAt() == null;
      if (actorType == AtorTipo.PACIENTE && unseen) {
        // M6: never silently resolve an alert the doctor has not seen.
        // Badge stays, flagged; doctor acknowledge/resolve clears it.
        // Source state is preserved (not overwritten by the correction).
        if (!stale.isNeedsDoctorReview()) {
          stale.setNeedsDoctorReview(true);
          stale.setReviewReason("patient_corrected_unseen");
          labAlertRepository.save(stale);
          audit(actorType, actorUserId, "lab_alert.review_required", stale,
              Map.of("ruleCode", stale.getRuleCode(),
                  "reason", "patient_corrected_unseen"));
        }
        continue;
      }
      stale.setStatus(LabAlertStatus.RESOLVED);
      stale.setResolvedAt(Instant.now());
      stale.setResolvedBy(null);
      stale.setResolutionReason(resultStillPresent
          ? LabAlertResolutionReason.CORRECTED_VALUE
          : LabAlertResolutionReason.RESULT_REMOVED);
      stale.setNeedsDoctorReview(false);
      stale.setReviewReason(null);
      if (labsReviewed) {
        stale.setSourceState(sourceState);
      }
      labAlertRepository.save(stale);
      audit(actorType, actorUserId, "lab_alert.auto_resolved", stale,
          Map.of(
              "ruleCode", stale.getRuleCode(),
              "reason", stale.getResolutionReason().getLabel()));
    }
  }

  /** M5/M9 creation guards: resurrection, duplicate exam, stale critical. */
  private boolean suppressCreation(Document document, CandidateLabResult candidate) {
    var c = candidate.candidate();
    java.time.LocalDate resultDate = candidate.labResult().getResultDate() != null
        ? candidate.labResult().getResultDate() : document.getDocumentDate();
    var resolved = labAlertRepository
        .findFirstByDocumentIdAndRuleCodeAndStatusOrderByResolvedAtDescIdDesc(
            document.getId(), c.ruleCode(), LabAlertStatus.RESOLVED);
    if (resolved.isPresent()
        && !materiallyWorse(resolved.get().getValueNumeric(), c.valueNumeric())) {
      return true;
    }
    if (resultDate != null && labAlertRepository
        .existsByPatientIdAndRuleCodeAndValueNumericAndComparatorAndUnitAndResultDateAndStatusInAndDocumentIdNot(
            document.getPatient().getId(), c.ruleCode(), c.valueNumeric(),
            c.comparator(), c.unit(), resultDate, OPEN_STATUSES, document.getId())) {
      return true;
    }
    return resultDate != null && labResultRepository.existsNewerNonCritical(
        document.getPatient().getId(), c.parameterCode(), c.unit(),
        c.threshold(), resultDate);
  }

  /** At least 20% below the previous snapshot (all rules alert on low). */
  static boolean materiallyWorse(
      java.math.BigDecimal previous, java.math.BigDecimal current) {
    return previous != null && current != null && previous.signum() > 0
        && current.compareTo(previous.multiply(new java.math.BigDecimal("0.8"))) <= 0;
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
    long activeCount = labAlertRepository.countDistinctActiveForPatient(patientId);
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
    return labAlertRepository.countDistinctActiveForPatient(patientId);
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
    if (alert.isNeedsDoctorReview()) {
      // Doctor has now seen the patient-corrected unseen alert (M6).
      alert.setNeedsDoctorReview(false);
      alert.setReviewReason(null);
      alert.setStatus(LabAlertStatus.RESOLVED);
      alert.setResolvedAt(Instant.now());
      alert.setResolvedBy(doctor);
      alert.setResolutionReason(LabAlertResolutionReason.DOCTOR_RESOLVED);
      labAlertRepository.save(alert);
      audit(AtorTipo.MEDICO, doctorUserId, "lab_alert.resolved", alert,
          Map.of("ruleCode", alert.getRuleCode(), "reason", "review_acknowledged"));
      return LabAlertDtos.LabAlertView.of(alert);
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
      alert.setNeedsDoctorReview(false);
      alert.setReviewReason(null);
      labAlertRepository.save(alert);
      audit(AtorTipo.MEDICO, doctorUserId, "lab_alert.resolved", alert,
          Map.of("ruleCode", alert.getRuleCode()));
    }
    return LabAlertDtos.LabAlertView.of(alert);
  }

  private boolean applySnapshot(
      LabAlert alert, CandidateLabResult candidateLabResult,
      LabAlertSourceState sourceState, Document document, boolean labsReviewed) {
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
            || (labsReviewed && alert.getSourceState() != sourceState)
            || !Objects.equals(alert.getExtractionLegibility(),
                document.getExtractionLegibility())
            || !Objects.equals(alert.getOriginalUnit(),
                candidateLabResult.labResult().getOriginalUnit())
            || !Objects.equals(alert.getResultDate(),
                candidateLabResult.labResult().getResultDate());
    alert.setLabResult(candidateLabResult.labResult());
    alert.setRuleCode(candidate.ruleCode());
    alert.setParameterCode(candidate.parameterCode());
    alert.setParameterName(candidate.parameterName());
    alert.setValueNumeric(candidate.valueNumeric());
    alert.setComparator(candidate.comparator());
    alert.setUnit(candidate.unit());
    alert.setThresholdNumeric(candidate.threshold());
    if (labsReviewed || alert.getSourceState() == null) {
      alert.setSourceState(sourceState);
    }
    alert.setExtractionLegibility(document.getExtractionLegibility());
    alert.setOriginalUnit(candidateLabResult.labResult().getOriginalUnit());
    alert.setResultDate(candidateLabResult.labResult().getResultDate() != null
        ? candidateLabResult.labResult().getResultDate() : document.getDocumentDate());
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
