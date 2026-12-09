package br.com.oncotimeline.documents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.com.oncotimeline.audit.AuditService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class StaleExtractionReaperServiceTest {

  @Mock private DocumentRepository documentRepository;
  @Mock private ExtractionQueue extractionQueue;
  @Mock private AuditService auditService;

  private StaleExtractionReaperService service;
  private Instant now;
  private Document document;

  @BeforeEach
  void setup() {
    service = new StaleExtractionReaperService(
        documentRepository, extractionQueue, auditService);
    now = Instant.parse("2026-12-09T12:00:00Z");
    document = new Document();
    document.setId(UUID.randomUUID());
    document.setStatus(DocumentStatus.PROCESSING);
    document.setExtractionAttempts(1);
  }

  private void stubCandidates() {
    when(documentRepository.findStaleExtractionCandidates(
        eq(DocumentStatus.PROCESSING), eq(DocumentStatus.QUEUED),
        eq(now.minus(Duration.ofMinutes(10))),
        eq(now.minus(Duration.ofMinutes(20))),
        any(Pageable.class))).thenReturn(List.of(document));
  }

  @Test
  void staleProcessingIsRequeuedAndEnqueued() {
    stubCandidates();
    when(documentRepository.claimStaleExtractionRequeue(
        eq(document.getId()), eq(now), any(), any(),
        eq(StaleExtractionReaperService.MAX_ATTEMPTS),
        eq(DocumentStatus.PROCESSING), eq(DocumentStatus.QUEUED))).thenReturn(1);

    var result = service.reapStale(now);

    assertEquals(1, result.requeuedCount());
    assertEquals(0, result.failedCount());
    verify(extractionQueue).enqueue(document.getId());
  }

  @Test
  void exhaustedAttemptsFailTerminallyWithoutEnqueue() {
    document.setExtractionAttempts(StaleExtractionReaperService.MAX_ATTEMPTS);
    stubCandidates();
    when(documentRepository.failStaleExtraction(
        eq(document.getId()), any(), any(),
        eq(StaleExtractionReaperService.MAX_ATTEMPTS),
        eq(DocumentStatus.PROCESSING), eq(DocumentStatus.FAILED))).thenReturn(1);

    var result = service.reapStale(now);

    assertEquals(0, result.requeuedCount());
    assertEquals(1, result.failedCount());
    verify(extractionQueue, never()).enqueue(any());
  }

  @Test
  void lostRequeueRaceDoesNotEnqueue() {
    stubCandidates();
    when(documentRepository.claimStaleExtractionRequeue(
        eq(document.getId()), eq(now), any(), any(), any(Integer.class),
        eq(DocumentStatus.PROCESSING), eq(DocumentStatus.QUEUED))).thenReturn(0);

    var result = service.reapStale(now);

    assertEquals(0, result.requeuedCount());
    verify(extractionQueue, never()).enqueue(any());
  }

  @Test
  void enqueueFailureIsCountedAndLeftForNextRun() {
    stubCandidates();
    when(documentRepository.claimStaleExtractionRequeue(
        eq(document.getId()), eq(now), any(), any(), any(Integer.class),
        eq(DocumentStatus.PROCESSING), eq(DocumentStatus.QUEUED))).thenReturn(1);
    doThrow(new IllegalStateException("SQS unavailable"))
        .when(extractionQueue).enqueue(document.getId());

    var result = service.reapStale(now);

    assertEquals(0, result.requeuedCount());
    assertEquals(1, result.enqueueFailedCount());
  }
}
