package br.com.oncotimeline.worker;

import java.util.Map;
import java.util.UUID;

/**
 * Persistence port for the worker. The JDBC implementation writes
 * documents/lab_results/audit_log directly; the status-transition and
 * normalization rules are shared with the API through document-core, so the
 * two deployables cannot drift.
 */
public interface DocumentStore {

  enum ClaimOutcome {
    /** This worker holds the lease and must extract. */
    CLAIMED,
    /** Already extracted/confirmed: duplicate delivery, nothing to do. */
    ALREADY_DONE,
    /** Another worker holds a fresh lease; its delivery will finish the job. */
    IN_PROGRESS,
    /** Upload never completed; a queue message should not exist. */
    NOT_READY,
    /** No such document (poison message). */
    NOT_FOUND,
    /** Consent revoked or deletion requested; re-consent re-enqueues. */
    BLOCKED_BY_PRIVACY
  }

  record Claim(ClaimOutcome outcome, WorkerDocument document) {
    static Claim of(ClaimOutcome outcome) {
      return new Claim(outcome, null);
    }
  }

  /**
   * Claims the document for extraction under {@code claimToken}. A FAILED
   * document is claimable again: that is the manual-reprocess path (DLQ
   * redrive or a fresh enqueue after the cause is fixed). EXTRACTED and
   * CONFIRMED documents are never re-claimed, so a duplicate delivery can
   * neither pay for a second model call nor overwrite patient confirmation.
   */
  Claim claim(UUID documentId, UUID claimToken);

  /**
   * Writes the extraction result, replaces lab_results, and audits
   * {@code document.extraction_completed} (ator_tipo SISTEMA) in one
   * transaction. Returns false when the lease was lost meanwhile, in which
   * case nothing is written.
   */
  boolean complete(
      WorkerDocument document, UUID claimToken, ParsedExtraction extraction,
      Map<String, Object> auditMetadata);

  /**
   * Marks the document FAILED with a safe error message and audits
   * {@code document.extraction_failed}. Returns false when the lease was
   * lost meanwhile.
   */
  boolean fail(
      WorkerDocument document, UUID claimToken, String safeErrorMessage,
      Map<String, Object> auditMetadata);

  /**
   * M13: fresh consent/deletion check immediately before the model call,
   * closing the claim-to-send TOCTOU window.
   */
  default boolean privacyAllowsProcessing(WorkerDocument document) {
    return true;
  }

}
