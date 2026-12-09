package br.com.oncotimeline.privacy;

import br.com.oncotimeline.alerts.LabAlertRepository;
import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.documents.Document;
import br.com.oncotimeline.documents.DocumentRepository;
import br.com.oncotimeline.documents.DocumentStorage;
import br.com.oncotimeline.documents.LabResultRepository;
import br.com.oncotimeline.domain.AtorTipo;
import br.com.oncotimeline.domain.AuditLogRepository;
import br.com.oncotimeline.domain.AuditResultado;
import br.com.oncotimeline.domain.ConsentRecordRepository;
import br.com.oncotimeline.domain.InviteTokenRepository;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.UserRepository;
import br.com.oncotimeline.reports.TimelineReportRepository;
import br.com.oncotimeline.timeline.ManualEventRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deferred account purge after the 30-day deletion window.
 *
 * <p>Order matters: claim a lease, delete every S3 version of each original,
 * then delete clinical/account rows in one DB transaction. A crash after S3
 * deletion is safe to retry because object deletion is idempotent and rows
 * still point at absent objects. Audit rows remain append-only; purge
 * anonymizes them (M14: patient_id FK-nulled, actor/resource UUIDs and
 * rule metadata stripped, counts/action/timestamp kept) so the retained
 * trail is not linkable to the purged patient. The purge audit itself
 * carries counts only and no patient/resource identifier.
 */
@Service
public class AccountPurgeService {

  private static final Logger log = LoggerFactory.getLogger(AccountPurgeService.class);
  private static final int BATCH_SIZE = 100;
  private static final Duration LEASE = Duration.ofHours(1);

  private final PatientRepository patientRepository;
  private final UserRepository userRepository;
  private final ConsentRecordRepository consentRecordRepository;
  private final InviteTokenRepository inviteTokenRepository;
  private final DocumentRepository documentRepository;
  private final LabResultRepository labResultRepository;
  private final ManualEventRepository manualEventRepository;
  private final LabAlertRepository labAlertRepository;
  private final TimelineReportRepository reportRepository;
  private final DocumentStorage documentStorage;
  private final AuditLogRepository auditLogRepository;
  private final AuditService auditService;
  private final TransactionTemplate transactionTemplate;

  public AccountPurgeService(
      PatientRepository patientRepository,
      UserRepository userRepository,
      ConsentRecordRepository consentRecordRepository,
      InviteTokenRepository inviteTokenRepository,
      DocumentRepository documentRepository,
      LabResultRepository labResultRepository,
      ManualEventRepository manualEventRepository,
      LabAlertRepository labAlertRepository,
      TimelineReportRepository reportRepository,
      DocumentStorage documentStorage,
      AuditLogRepository auditLogRepository,
      AuditService auditService,
      PlatformTransactionManager transactionManager) {
    this.patientRepository = patientRepository;
    this.userRepository = userRepository;
    this.consentRecordRepository = consentRecordRepository;
    this.inviteTokenRepository = inviteTokenRepository;
    this.documentRepository = documentRepository;
    this.labResultRepository = labResultRepository;
    this.manualEventRepository = manualEventRepository;
    this.labAlertRepository = labAlertRepository;
    this.reportRepository = reportRepository;
    this.documentStorage = documentStorage;
    this.auditLogRepository = auditLogRepository;
    this.auditService = auditService;
    this.transactionTemplate = new TransactionTemplate(transactionManager);
  }

  @Scheduled(cron = "0 17 3 * * *", zone = "America/Sao_Paulo")
  public void scheduledPurge() {
    purgeDue(Instant.now());
  }

  /** Returns how many accounts were fully purged in this run. */
  public int purgeDue(Instant now) {
    List<Patient> due = patientRepository
        .findByDeletionRequestedAtIsNotNullAndPurgeAfterLessThanEqualOrderByPurgeAfterAscIdAsc(
            now, PageRequest.of(0, BATCH_SIZE));
    int purged = 0;
    for (Patient candidate : due) {
      try {
        if (purgeOne(candidate.getId(), now)) {
          purged++;
        }
      } catch (RuntimeException exception) {
        // No patient identifier or clinical detail in logs. The lease expires
        // and a later run retries; deletion remains blocked meanwhile.
        log.error("Account purge failed; will retry after lease expiry", exception);
      }
    }
    return purged;
  }

  boolean purgeOne(UUID patientId, Instant now) {
    int claimed = patientRepository.claimPurge(patientId, now, now.minus(LEASE));
    if (claimed == 0) {
      return false;
    }
    long documentTotal = documentRepository.countByPatientId(patientId);
    int pageSize = 1000;
    for (int page = 0; (long) page * pageSize < documentTotal; page++) {
      documentRepository
          .findByPatientIdOrderByCreatedAtAscIdAsc(patientId, PageRequest.of(page, pageSize))
          .forEach(document -> documentStorage.deleteAllVersions(document.getStorageKey()));
    }

    transactionTemplate.executeWithoutResult(status -> {
      Patient patient = patientRepository.findById(patientId).orElse(null);
      if (patient == null) {
        return;
      }
      long documentCount = documentRepository.countByPatientId(patientId);
      long eventCount = manualEventRepository.countByPatientId(patientId);
      long labCount = labResultRepository.countByPatientId(patientId);
      UUID userId = patient.getUser().getId();
      // Capture audit row ids before the patient delete FK-nulls patient_id;
      // afterwards they are indistinguishable from other anonymized rows.
      List<Long> auditIds = auditLogRepository.findIdsByPatientId(patientId);

      labAlertRepository.deleteByPatientId(patientId);
      reportRepository.deleteByPatientId(patientId);
      labResultRepository.deleteByPatientId(patientId);
      documentRepository.deleteByPatientId(patientId);
      manualEventRepository.deleteByPatientId(patientId);
      consentRecordRepository.deleteByPatientId(patientId);
      inviteTokenRepository.deleteByPatientId(patientId);
      patientRepository.delete(patient);
      patientRepository.flush();
      if (!auditIds.isEmpty()) {
        auditLogRepository.anonymizeByIds(auditIds);
      }
      userRepository.deleteById(userId);
      auditService.registrar(AtorTipo.SISTEMA, null, "account.purged", "account",
          null, null,
          Map.of(
              "documentCount", documentCount,
              "eventCount", eventCount,
              "labResultCount", labCount),
          AuditResultado.OK);
    });
    return true;
  }
}
