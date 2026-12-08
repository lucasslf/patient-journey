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
      case ALREADY_DONE, IN_PROGRESS, NOT_READY, NOT_FOUND, BLOCKED_BY_PRIVACY -> {
        // Duplicate delivery, a peer worker holds the lease, or a poison
        // message: deleting the message is correct in every case. If the
        // lease holder dies, its own message redelivers after the
        // visibility timeout and reclaims the stale lease.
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
        System.out.println("extraction lease lost document=" + documentId);
      }
    } catch (ExtractionFailure failure) {
      store.fail(document, claimToken, failure.getMessage(),
          Map.of("errorCode", failure.code()));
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
