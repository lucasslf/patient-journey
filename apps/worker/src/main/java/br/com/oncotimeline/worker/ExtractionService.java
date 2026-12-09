package br.com.oncotimeline.worker;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One document per invocation (SQS batch_size=1, body is the document_id).
 *
 * <p>Failure policy: document-intrinsic failures ({@link ExtractionFailure})
 * mark the document FAILED and return normally, so the message is deleted
 * instead of looping. Everything else (Bedrock throttling, S3/DB/secrets
 * transients, misconfiguration) propagates so SQS redelivers with backoff;
 * on the last receive the document is marked FAILED first, so it is visible
 * as failed while the message lands in the DLQ for inspection/redrive.
 * Idempotency is by document_id plus the claim lease in the store.
 */
public class ExtractionService {

  /** Fetches the stored original (S3 in production). */
  public interface OriginalFetcher {
    byte[] fetch(WorkerDocument document);
  }

  private final DocumentStore store;
  private final OriginalFetcher fetcher;
  private final ContentPreparer preparer;
  private final Extractor extractor;
  private final ExtractionOutputParser parser;
  private final int maxReceiveCount;

  public ExtractionService(
      DocumentStore store, OriginalFetcher fetcher, ContentPreparer preparer,
      Extractor extractor, ExtractionOutputParser parser, int maxReceiveCount) {
    this.store = store;
    this.fetcher = fetcher;
    this.preparer = preparer;
    this.extractor = extractor;
    this.parser = parser;
    this.maxReceiveCount = maxReceiveCount;
  }

  public void process(UUID documentId, int receiveCount) {
    UUID claimToken = UUID.randomUUID();
    DocumentStore.Claim claim = store.claim(documentId, claimToken);
    switch (claim.outcome()) {
      case IN_PROGRESS -> {
        // H8: a peer holds a fresh lease, but deleting this message could
        // strand the document if that peer dies after its own message was
        // consumed (e.g. re-consent requeue during a live lease). Throw so
        // SQS redelivers after the visibility timeout (900s > 300s lease):
        // by then the document is done, blocked, or reclaimable.
        throw new IllegalStateException(
            "Extraction already in progress; redeliver document=" + documentId);
      }
      case ALREADY_DONE, NOT_READY, NOT_FOUND, BLOCKED_BY_PRIVACY -> {
        // Duplicate delivery or a poison message: deleting is correct.
        // BLOCKED_BY_PRIVACY is re-enqueued by re-consent (and the API
        // reaper only requeues consent-active stale rows).
        System.out.println("extraction skipped document=" + documentId
            + " outcome=" + claim.outcome());
        return;
      }
      case CLAIMED -> {
        // fall through
      }
    }

    WorkerDocument document = claim.document();
    try {
      byte[] original = fetcher.fetch(document);
      List<ContentPreparer.PreparedContent> parts = preparer.prepare(document, original);
      if (!store.privacyAllowsProcessing(document)) {
        // M13 TOCTOU: consent revoked/deletion requested after the claim.
        // Do not send the document to the model; throw so redelivery
        // resolves to BLOCKED_BY_PRIVACY (re-consent re-enqueues).
        throw new IllegalStateException(
            "Consent revoked before model call; redeliver document=" + documentId);
      }
      Extractor.ModelOutput output = extractor.extract(parts);
      ParsedExtraction extraction = parser.parse(output.json());

      Map<String, Object> metadata = new LinkedHashMap<>();
      metadata.put("category", extraction.category().getLabel());
      metadata.put("labResultCount", extraction.labResults().size());
      metadata.put("legibility", extraction.legibility());
      metadata.put("modelId", output.modelId());
      if (output.inputTokens() != null) {
        metadata.put("inputTokens", output.inputTokens());
      }
      if (output.outputTokens() != null) {
        metadata.put("outputTokens", output.outputTokens());
      }
      if (!store.complete(document, claimToken, extraction, metadata)) {
        // H8: lease lost or consent revoked mid-flight. Nothing was
        // written; throw so the message redelivers instead of being
        // deleted with the document stranded in PROCESSING. Redelivery
        // resolves to ALREADY_DONE / BLOCKED_BY_PRIVACY / a fresh claim.
        throw new IllegalStateException(
            "Extraction lease lost on complete; redeliver document=" + documentId);
      }
    } catch (ExtractionFailure failure) {
      if (failure.retryable() && receiveCount < maxReceiveCount) {
        // M17: transient model-output error; a fresh model call may
        // succeed. Redeliver instead of terminally failing the document.
        throw new IllegalStateException(
            "Retryable extraction failure " + failure.code()
                + "; redeliver document=" + documentId);
      }
      if (!store.fail(document, claimToken, failure.getMessage(),
          Map.of("errorCode", failure.code()))) {
        throw new IllegalStateException(
            "Extraction lease lost on fail; redeliver document=" + documentId);
      }
    } catch (RuntimeException e) {
      if (receiveCount >= maxReceiveCount) {
        try {
          store.fail(document, claimToken,
              "Não foi possível processar este documento no momento. "
                  + "Tente enviar novamente mais tarde.",
              Map.of("errorCode", "extraction_retries_exhausted",
                  "receiveCount", receiveCount));
        } catch (RuntimeException failError) {
          e.addSuppressed(failError);
        }
      }
      throw e;
    }
  }
}
