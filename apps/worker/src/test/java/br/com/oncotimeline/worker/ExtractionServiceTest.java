package br.com.oncotimeline.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.oncotimeline.documents.DocumentStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ExtractionServiceTest {

  private static final UUID DOCUMENT_ID = UUID.randomUUID();
  private static final String MODEL_JSON = """
      {"category": "laboratory", "documentDate": "2026-04-18", "legibility": "clear",
       "objective": {"examName": "Hemograma", "facilityName": null,
                     "collectionDate": null, "fields": []},
       "labResults": [
         {"parameterCode": null, "parameterName": "Segmentados", "value": "850",
          "valueText": null, "unit": "/mm3", "referenceLow": null,
          "referenceHigh": null, "referenceText": null, "resultDate": null}],
       "doctorOnly": {"interpretation": null, "conclusion": null}}
      """;

  private final FakeStore store = new FakeStore();
  private Extractor extractor = parts ->
      new Extractor.ModelOutput(MODEL_JSON, 100, 50, "global.anthropic.claude-sonnet-5-5");

  private ExtractionService service() {
    return new ExtractionService(
        store,
        document -> new byte[] {(byte) 0xFF, (byte) 0xD8, 1, 2},
        new ContentPreparer(),
        extractor,
        new ExtractionOutputParser(),
        5);
  }

  private WorkerDocument document(String contentType, long sizeBytes) {
    return new WorkerDocument(DOCUMENT_ID, UUID.randomUUID(), null, null,
        contentType, sizeBytes, "documents/x/original.jpg", null, DocumentStatus.QUEUED);
  }

  @Test
  void extractsAndCompletesWithNormalizedLabResults() {
    store.claim = new DocumentStore.Claim(
        DocumentStore.ClaimOutcome.CLAIMED, document("image/png", TINY_PNG.length));
    ExtractionService service = new ExtractionService(
        store, document -> TINY_PNG, new ContentPreparer(), extractor,
        new ExtractionOutputParser(), 5);

    service.process(DOCUMENT_ID, 1);

    assertNotNull(store.completed);
    assertEquals("neutrophils", store.completed.labResults().get(0).parameterCode());
    assertEquals("laboratory", store.completedMetadata.get("category"));
    assertNull(store.failureMessage);
  }

  @Test
  void duplicateDeliveryOfExtractedDocumentDoesNotCallTheModel() {
    store.claim = DocumentStore.Claim.of(DocumentStore.ClaimOutcome.ALREADY_DONE);
    extractor = parts -> {
      throw new AssertionError("model must not be called for a duplicate delivery");
    };

    service().process(DOCUMENT_ID, 2);

    assertNull(store.completed);
    assertNull(store.failureMessage);
  }

  @Test
  void revokedConsentDoesNotCallModelOrFailDocument() {
    store.claim = DocumentStore.Claim.of(DocumentStore.ClaimOutcome.BLOCKED_BY_PRIVACY);
    extractor = parts -> {
      throw new AssertionError("model must not be called after consent revocation");
    };

    service().process(DOCUMENT_ID, 1);

    assertNull(store.completed);
    assertNull(store.failureMessage);
  }

  @Test
  void heicDocumentFailsTerminallyWithoutModelCall() {
    store.claim = new DocumentStore.Claim(
        DocumentStore.ClaimOutcome.CLAIMED, document("image/heic", 4));
    extractor = parts -> {
      throw new AssertionError("model must not be called for HEIC");
    };

    service().process(DOCUMENT_ID, 1);

    assertNull(store.completed);
    assertTrue(store.failureMessage.contains("JPG, PNG ou WebP"));
    assertEquals("unsupported_file_type", store.failureMetadata.get("errorCode"));
  }

  @Test
  void retryableFailurePropagatesAndOnlyFailsDocumentOnLastReceive() {
    store.claim = new DocumentStore.Claim(
        DocumentStore.ClaimOutcome.CLAIMED, document("image/png", TINY_PNG.length));
    extractor = parts -> {
      throw new IllegalStateException("throttled");
    };
    ExtractionService service = new ExtractionService(
        store, document -> TINY_PNG, new ContentPreparer(), extractor,
        new ExtractionOutputParser(), 5);

    assertThrows(IllegalStateException.class, () -> service.process(DOCUMENT_ID, 1));
    assertNull(store.failureMessage);

    assertThrows(IllegalStateException.class, () -> service.process(DOCUMENT_ID, 5));
    assertNotNull(store.failureMessage);
    assertEquals("extraction_retries_exhausted",
        store.failureMetadata.get("errorCode"));
  }

  @Test
  void inProgressRedeliversInsteadOfDeletingMessage() {
    // H8: re-consent requeue during a live lease must not be eaten.
    store.claim = DocumentStore.Claim.of(DocumentStore.ClaimOutcome.IN_PROGRESS);
    extractor = parts -> {
      throw new AssertionError("model must not be called while lease is held");
    };

    assertThrows(IllegalStateException.class, () -> service().process(DOCUMENT_ID, 1));
  }

  @Test
  void completeReturningFalseRedeliversInsteadOfStranding() {
    store.claim = new DocumentStore.Claim(
        DocumentStore.ClaimOutcome.CLAIMED, document("image/png", TINY_PNG.length));
    store.completeResult = false;
    ExtractionService service = new ExtractionService(
        store, document -> TINY_PNG, new ContentPreparer(), extractor,
        new ExtractionOutputParser(), 5);

    assertThrows(IllegalStateException.class, () -> service.process(DOCUMENT_ID, 1));
  }

  @Test
  void failReturningFalseRedeliversInsteadOfStranding() {
    store.claim = new DocumentStore.Claim(
        DocumentStore.ClaimOutcome.CLAIMED, document("image/heic", 4));
    store.failResult = false;

    assertThrows(IllegalStateException.class, () -> service().process(DOCUMENT_ID, 1));
  }

  @Test
  @Test
  void consentRevokedAfterClaimBlocksModelCall() {
    store.claim = new DocumentStore.Claim(
        DocumentStore.ClaimOutcome.CLAIMED, document("image/png", TINY_PNG.length));
    store.privacyAllows = false;
    extractor = parts -> {
      throw new AssertionError("model must not be called after revocation (M13)");
    };
    ExtractionService service = new ExtractionService(
        store, document -> TINY_PNG, new ContentPreparer(), extractor,
        new ExtractionOutputParser(), 5);

    assertThrows(IllegalStateException.class, () -> service.process(DOCUMENT_ID, 1));
    assertNull(store.completed);
    assertNull(store.failureMessage);
  }

  @Test
  void invalidModelOutputRetriesUntilReceiveCap() {
    store.claim = new DocumentStore.Claim(
        DocumentStore.ClaimOutcome.CLAIMED, document("image/png", TINY_PNG.length));
    extractor = parts -> new Extractor.ModelOutput("not json", 1, 1, "m");
    ExtractionService service = new ExtractionService(
        store, document -> TINY_PNG, new ContentPreparer(), extractor,
        new ExtractionOutputParser(), 5);

    // M17: transient model-output error redelivers, document not failed yet.
    assertThrows(IllegalStateException.class, () -> service.process(DOCUMENT_ID, 1));
    assertNull(store.failureMessage);
    // At the cap it fails terminally with the safe message.
    service.process(DOCUMENT_ID, 5);
    assertNotNull(store.failureMessage);
    assertEquals("invalid_extraction_output", store.failureMetadata.get("errorCode"));
  }

  @Test
  void parsesBareUuidAndJsonBodies() {
    assertEquals(DOCUMENT_ID, ExtractionHandler.parseDocumentId(DOCUMENT_ID.toString()));
    assertEquals(DOCUMENT_ID, ExtractionHandler.parseDocumentId(
        "{\"document_id\": \"" + DOCUMENT_ID + "\"}"));
    assertThrows(IllegalArgumentException.class,
        () -> ExtractionHandler.parseDocumentId("hello"));
  }

  /** 1x1 transparent PNG. */
  private static final byte[] TINY_PNG = java.util.Base64.getDecoder().decode(
      "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8Xw8AAwMCAO+ip1s"
          + "AAAAASUVORK5CYII=");

  private static final class FakeStore implements DocumentStore {
    Claim claim;
    ParsedExtraction completed;
    Map<String, Object> completedMetadata;
    String failureMessage;
    Map<String, Object> failureMetadata;
    boolean completeResult = true;
    boolean failResult = true;
    boolean privacyAllows = true;
    final List<UUID> claims = new ArrayList<>();

    @Override
    public Claim claim(UUID documentId, UUID claimToken) {
      claims.add(documentId);
      return claim;
    }

    @Override
    public boolean complete(WorkerDocument document, UUID claimToken,
        ParsedExtraction extraction, Map<String, Object> auditMetadata) {
      completed = extraction;
      completedMetadata = auditMetadata;
      return completeResult;
    }

    @Override
    public boolean privacyAllowsProcessing(WorkerDocument document) {
      return privacyAllows;
    }

    @Override
    public boolean fail(WorkerDocument document, UUID claimToken,
        String safeErrorMessage, Map<String, Object> auditMetadata) {
      failureMessage = safeErrorMessage;
      failureMetadata = auditMetadata;
      return failResult;
    }
  }
}
