package br.com.oncotimeline.documents;

import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.domain.AtorTipo;
import br.com.oncotimeline.domain.AuditResultado;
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

/**
 * Expires abandoned pending uploads and removes any partial/orphan object.
 *
 * <p>Presigned PUT URLs live for minutes and can be refreshed while the row
 * is pending. Cleanup therefore waits a configurable grace period (24 hours
 * by default) after the last issued URL expires. Each row is claimed with an
 * atomic status/lease transition before S3 is touched; complete-upload and
 * URL refresh use the opposite atomic transitions, so exactly one side wins.
 * S3 deletion is idempotent and happens before the row is marked expired. If
 * S3 fails, the claim is released and a later run retries without losing the
 * DB record. Consent revocation/deletion does not stop this job: it performs
 * no clinical processing, only removal of an abandoned original, and account
 * purge remains safe because object deletion and the final transition are
 * both idempotent/conditional.
 */
@Service
public class PendingUploadCleanupService {

  private static final Logger log = LoggerFactory.getLogger(PendingUploadCleanupService.class);
  static final int BATCH_SIZE = 100;
  static final Duration LEASE = Duration.ofHours(1);

  private final DocumentRepository documentRepository;
  private final DocumentStorage documentStorage;
  private final AuditService auditService;
  private final DocumentProperties properties;

  public PendingUploadCleanupService(
      DocumentRepository documentRepository,
      DocumentStorage documentStorage,
      AuditService auditService,
      DocumentProperties properties) {
    this.documentRepository = documentRepository;
    this.documentStorage = documentStorage;
    this.auditService = auditService;
    this.properties = properties;
  }

  @Scheduled(cron = "0 23 * * * *", zone = "America/Sao_Paulo")
  public void scheduledCleanup() {
    cleanupStale(Instant.now());
  }

  /** Returns expired/failed counts for this bounded run. */
  public CleanupResult cleanupStale(Instant now) {
    Instant cutoff = now.minus(Duration.ofHours(properties.pendingUploadCleanupGraceHours()));
    Instant staleBefore = now.minus(LEASE);
    List<Document> candidates = documentRepository.findStalePendingUploads(
        DocumentStatus.PENDING_UPLOAD, cutoff, staleBefore, PageRequest.of(0, BATCH_SIZE));
    int expired = 0;
    int failed = 0;
    for (Document candidate : candidates) {
      UUID claimToken = UUID.randomUUID();
      int claimed = documentRepository.claimPendingUploadCleanup(
          candidate.getId(), claimToken, now, cutoff, staleBefore,
          DocumentStatus.PENDING_UPLOAD);
      if (claimed == 0) {
        continue;
      }
      try {
        documentStorage.deleteAllVersions(candidate.getStorageKey());
        int transitioned = documentRepository.expireClaimedPendingUpload(
            candidate.getId(), claimToken,
            DocumentStatus.PENDING_UPLOAD, DocumentStatus.UPLOAD_EXPIRED);
        if (transitioned == 1) {
          expired++;
        }
      } catch (RuntimeException exception) {
        failed++;
        try {
          documentRepository.releasePendingUploadCleanupClaim(
              candidate.getId(), claimToken, DocumentStatus.PENDING_UPLOAD);
        } catch (RuntimeException releaseFailure) {
          // The lease expiry is the fallback retry path.
          log.error("Pending-upload cleanup claim release failed; lease will expire",
              releaseFailure);
        }
        // No document/patient identifier or storage key in logs.
        log.error("Pending-upload cleanup failed; will retry", exception);
      }
    }
    if (expired > 0 || failed > 0) {
      auditService.registrar(AtorTipo.SISTEMA, null,
          "document.pending_upload_cleanup", "document", null, null,
          Map.of("expiredCount", expired, "failedCount", failed),
          failed == 0 ? AuditResultado.OK : AuditResultado.ERRO);
    }
    return new CleanupResult(expired, failed);
  }

  public record CleanupResult(int expiredCount, int failedCount) {
  }
}
