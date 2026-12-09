package br.com.oncotimeline.documents;

import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.domain.AtorTipo;
import br.com.oncotimeline.domain.AuditResultado;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * H8: recovers extractions stranded in PROCESSING/QUEUED.
 *
 * <p>A worker killed by timeout/OOM never calls {@code fail()}; its SQS
 * message redelivers, but if receives are exhausted the message lands in
 * the DLQ and nothing would ever touch the row again — the patient saw
 * "lendo" forever. This reaper requeues consent-active rows whose claim
 * lease is stale (10 min, above the 300s lease + 150s Lambda timeout) and
 * QUEUED rows older than the 900s visibility timeout plus margin. Rows
 * that exhausted {@link #MAX_ATTEMPTS} claims are failed terminally with a
 * patient-visible error instead of looping. Enqueue failure leaves the row
 * QUEUED with a fresh {@code queuedAt}; a later run retries it. Audit
 * metadata carries counts only.
 */
@Service
public class StaleExtractionReaperService {

  private static final Logger log =
      LoggerFactory.getLogger(StaleExtractionReaperService.class);
  static final int BATCH_SIZE = 100;
  static final int MAX_ATTEMPTS = 10;
  static final Duration PROCESSING_STALE_AFTER = Duration.ofMinutes(10);
  static final Duration QUEUED_STALE_AFTER = Duration.ofMinutes(20);
  static final String EXHAUSTED_ERROR =
      "Não foi possível processar este documento no momento. "
          + "Tente enviar novamente mais tarde.";

  private final DocumentRepository documentRepository;
  private final ExtractionQueue extractionQueue;
  private final AuditService auditService;

  public StaleExtractionReaperService(
      DocumentRepository documentRepository,
      ExtractionQueue extractionQueue,
      AuditService auditService) {
    this.documentRepository = documentRepository;
    this.extractionQueue = extractionQueue;
    this.auditService = auditService;
  }

  @Scheduled(cron = "0 */5 * * * *", zone = "America/Sao_Paulo")
  public void scheduledReap() {
    reapStale(Instant.now());
  }

  /** Returns requeued/failed/failed-enqueue counts for this bounded run. */
  public ReapResult reapStale(Instant now) {
    Instant processingStaleBefore = now.minus(PROCESSING_STALE_AFTER);
    Instant queuedStaleBefore = now.minus(QUEUED_STALE_AFTER);
    List<Document> candidates = documentRepository.findStaleExtractionCandidates(
        DocumentStatus.PROCESSING, DocumentStatus.QUEUED,
        processingStaleBefore, queuedStaleBefore,
        PageRequest.of(0, BATCH_SIZE));
    int requeued = 0;
    int failed = 0;
    int enqueueFailed = 0;
    for (Document candidate : candidates) {
      if (candidate.getStatus() == DocumentStatus.PROCESSING
          && candidate.getExtractionAttempts() >= MAX_ATTEMPTS) {
        int transitioned = documentRepository.failStaleExtraction(
            candidate.getId(), EXHAUSTED_ERROR, processingStaleBefore,
            MAX_ATTEMPTS, DocumentStatus.PROCESSING, DocumentStatus.FAILED);
        if (transitioned == 1) {
          failed++;
        }
        continue;
      }
      int claimed = documentRepository.claimStaleExtractionRequeue(
          candidate.getId(), now, processingStaleBefore, queuedStaleBefore,
          MAX_ATTEMPTS, DocumentStatus.PROCESSING, DocumentStatus.QUEUED);
      if (claimed == 0) {
        continue;
      }
      try {
        extractionQueue.enqueue(candidate.getId());
        requeued++;
      } catch (RuntimeException exception) {
        enqueueFailed++;
        // Row stays QUEUED; once queuedAt is stale a later run retries.
        log.error("Stale-extraction requeue enqueue failed; will retry", exception);
      }
    }
    if (requeued > 0 || failed > 0 || enqueueFailed > 0) {
      auditService.registrar(AtorTipo.SISTEMA, null,
          "document.extraction_reaper", "document", null, null,
          Map.of("requeuedCount", requeued, "failedCount", failed,
              "enqueueFailedCount", enqueueFailed),
          enqueueFailed == 0 ? AuditResultado.OK : AuditResultado.ERRO);
    }
    return new ReapResult(requeued, failed, enqueueFailed);
  }

  public record ReapResult(int requeuedCount, int failedCount, int enqueueFailedCount) {
  }
}
