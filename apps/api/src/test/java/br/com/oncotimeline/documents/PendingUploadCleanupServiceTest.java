package br.com.oncotimeline.documents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.com.oncotimeline.audit.AuditService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class PendingUploadCleanupServiceTest {

  @Mock private DocumentRepository documentRepository;
  @Mock private DocumentStorage documentStorage;
  @Mock private AuditService auditService;

  private PendingUploadCleanupService service;
  private Document document;
  private Instant now;

  @BeforeEach
  void setup() {
    service = new PendingUploadCleanupService(
        documentRepository, documentStorage, auditService,
        new DocumentProperties("bucket", "queue", "sa-east-1", "", 10, 5,
            26_214_400, 24));
    now = Instant.parse("2026-12-09T12:00:00Z");
    document = new Document();
    document.setId(UUID.randomUUID());
    document.setStorageKey("documents/secret/original.pdf");
    document.setStatus(DocumentStatus.PENDING_UPLOAD);
    document.setUploadExpiresAt(now.minus(Duration.ofHours(24)));
  }

  @Test
  void boundaryCutoffDeletesObjectBeforeExpiringAndAuditsCountsOnly() {
    stubCandidates();
    when(documentRepository.claimPendingUploadCleanup(
        eq(document.getId()), any(), eq(now),
        eq(now.minus(Duration.ofHours(24))), eq(now.minus(Duration.ofHours(1))),
        eq(DocumentStatus.PENDING_UPLOAD))).thenReturn(1);
    when(documentRepository.expireClaimedPendingUpload(
        eq(document.getId()), any(),
        eq(DocumentStatus.PENDING_UPLOAD), eq(DocumentStatus.UPLOAD_EXPIRED)))
        .thenReturn(1);

    var result = service.cleanupStale(now);

    assertEquals(1, result.expiredCount());
    assertEquals(0, result.failedCount());
    InOrder order = inOrder(documentStorage, documentRepository);
    order.verify(documentStorage).deleteAllVersions(document.getStorageKey());
    order.verify(documentRepository).expireClaimedPendingUpload(
        eq(document.getId()), any(),
        eq(DocumentStatus.PENDING_UPLOAD), eq(DocumentStatus.UPLOAD_EXPIRED));
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> metadata = ArgumentCaptor.forClass(Map.class);
    verify(auditService).registrar(any(), eq(null),
        eq("document.pending_upload_cleanup"), eq("document"), eq(null), eq(null),
        metadata.capture(), any());
    assertEquals(Map.of("expiredCount", 1, "failedCount", 0), metadata.getValue());
    assertFalse(metadata.getValue().toString().contains(document.getId().toString()));
    assertFalse(metadata.getValue().toString().contains(document.getStorageKey()));
  }

  @Test
  void lostClaimRaceDoesNotTouchStorage() {
    stubCandidates();
    when(documentRepository.claimPendingUploadCleanup(
        eq(document.getId()), any(), eq(now), any(), any(),
        eq(DocumentStatus.PENDING_UPLOAD))).thenReturn(0);

    var result = service.cleanupStale(now);

    assertEquals(0, result.expiredCount());
    verify(documentStorage, never()).deleteAllVersions(any());
    verify(auditService, never()).registrar(any(), any(), any(), any(), any(), any(), any(), any());
  }

  @Test
  void storageFailureReleasesClaimAndLeavesRowPendingForRetry() {
    stubCandidates();
    when(documentRepository.claimPendingUploadCleanup(
        eq(document.getId()), any(), eq(now), any(), any(),
        eq(DocumentStatus.PENDING_UPLOAD))).thenReturn(1);
    doThrow(new IllegalStateException("S3 unavailable"))
        .when(documentStorage).deleteAllVersions(document.getStorageKey());

    var result = service.cleanupStale(now);

    assertEquals(0, result.expiredCount());
    assertEquals(1, result.failedCount());
    verify(documentRepository).releasePendingUploadCleanupClaim(
        eq(document.getId()), any(), eq(DocumentStatus.PENDING_UPLOAD));
    verify(documentRepository, never()).expireClaimedPendingUpload(
        any(), any(), any(), any());
  }

  @Test
  void alreadyTransitionedRowIsIdempotentNoCount() {
    stubCandidates();
    when(documentRepository.claimPendingUploadCleanup(
        eq(document.getId()), any(), eq(now), any(), any(),
        eq(DocumentStatus.PENDING_UPLOAD))).thenReturn(1);
    when(documentRepository.expireClaimedPendingUpload(
        eq(document.getId()), any(),
        eq(DocumentStatus.PENDING_UPLOAD), eq(DocumentStatus.UPLOAD_EXPIRED)))
        .thenReturn(0);

    var result = service.cleanupStale(now);

    assertEquals(0, result.expiredCount());
    verify(documentStorage).deleteAllVersions(document.getStorageKey());
  }

  private void stubCandidates() {
    when(documentRepository.findStalePendingUploads(
        eq(DocumentStatus.PENDING_UPLOAD),
        eq(now.minus(Duration.ofHours(24))),
        eq(now.minus(Duration.ofHours(1))),
        any(Pageable.class))).thenReturn(List.of(document));
  }
}
