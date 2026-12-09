package br.com.oncotimeline.documents;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface DocumentRepository extends JpaRepository<Document, UUID> {

  @Query("""
      select d from Document d
      where d.patient.id = :patientId
        and (:category is null or cast(d.category as string) = :category)
        and (:status is null or cast(d.status as string) = :status)
        and (cast(:fromDate as date) is null or d.documentDate >= :fromDate)
        and (cast(:toDate as date) is null or d.documentDate <= :toDate)
        and (cast(:query as string) is null
             or lower(d.title) like lower(concat('%', cast(:query as string), '%')) escape '\\'
             or lower(d.originalFilename) like lower(concat('%', cast(:query as string), '%')) escape '\\')
      """)
  Page<Document> searchByPatientId(
      @Param("patientId") UUID patientId,
      @Param("query") String query,
      @Param("category") String category,
      @Param("status") String status,
      @Param("fromDate") LocalDate fromDate,
      @Param("toDate") LocalDate toDate,
      Pageable pageable);

  /**
   * Timeline documents are dated, actually uploaded documents. Pending and
   * expired uploads are not journey items yet; undated documents remain in
   * the library until a date is supplied or extracted. The category sentinel
   * {@code UNCLASSIFIED} selects documents without a category.
   */
  @Query("""
      select d from Document d
      where d.patient.id = :patientId
        and d.documentDate is not null
        and cast(d.status as string) not in ('PENDING_UPLOAD', 'UPLOAD_EXPIRED')
        and (:category is null
             or (:category = 'UNCLASSIFIED' and d.category is null)
             or cast(d.category as string) = :category)
        and (cast(:fromDate as date) is null or d.documentDate >= :fromDate)
        and (cast(:toDate as date) is null or d.documentDate <= :toDate)
      order by d.documentDate asc, d.createdAt asc, d.id asc
      """)
  List<Document> findTimelineDocuments(
      @Param("patientId") UUID patientId,
      @Param("category") String category,
      @Param("fromDate") LocalDate fromDate,
      @Param("toDate") LocalDate toDate,
      Pageable pageable);

  @Query("""
      select count(d) from Document d
      where d.patient.id = :patientId
        and d.documentDate is not null
        and cast(d.status as string) not in ('PENDING_UPLOAD', 'UPLOAD_EXPIRED')
        and (:category is null
             or (:category = 'UNCLASSIFIED' and d.category is null)
             or cast(d.category as string) = :category)
        and (cast(:fromDate as date) is null or d.documentDate >= :fromDate)
        and (cast(:toDate as date) is null or d.documentDate <= :toDate)
      """)
  long countTimelineDocuments(
      @Param("patientId") UUID patientId,
      @Param("category") String category,
      @Param("fromDate") LocalDate fromDate,
      @Param("toDate") LocalDate toDate);

  long countByPatientId(UUID patientId);

  long countByPatientIdAndCreatedAtAfter(UUID patientId, java.time.Instant after);

  List<Document> findByPatientIdOrderByCreatedAtAscIdAsc(UUID patientId, Pageable pageable);

  List<Document> findByPatientIdAndStatusInOrderByCreatedAtAscIdAsc(
      UUID patientId, Collection<DocumentStatus> statuses, Pageable pageable);

  void deleteByPatientId(UUID patientId);

  long countByPatientIdAndStatusInAndDoctorValidatedAtIsNull(
      UUID patientId, Collection<DocumentStatus> statuses);

  long countByPatientIdAndDoctorRelevantTrue(UUID patientId);

  long countByPatientIdAndIncludeInReportTrue(UUID patientId);

  Optional<Document> findFirstByPatientIdOrderByCreatedAtDescIdDesc(UUID patientId);

  Optional<Document> findFirstByPatientIdOrderByUpdatedAtDescIdDesc(UUID patientId);

  /**
   * Doctor search (RF-15, without medication: the MVP collects no medication
   * name). Scope is always the authenticated doctor's linked patients. Free
   * text matches document title/filename, patient name, informed/validated
   * diagnosis, current treatment, or a manual event title/complement for the
   * same patient. Treatment/event-type filters match through recorded manual
   * events for that patient; there is no document-to-event link in the MVP.
   */
  @Query("""
      select d from Document d join d.patient p
      where p.doctor.id = :doctorId
        and p.dischargedAt is null
        and p.deletionRequestedAt is null
        and exists (
          select c.id from ConsentRecord c
          where c.patient = p and c.revogadoEm is null)
        and (:patientId is null or p.id = :patientId)
        and (:category is null or cast(d.category as string) = :category)
        and (:status is null or cast(d.status as string) = :status)
        and (cast(:fromDate as date) is null or d.documentDate >= :fromDate)
        and (cast(:toDate as date) is null or d.documentDate <= :toDate)
        and (:eventType is null or exists (
              select e.id from ManualEvent e
              where e.patient.id = p.id
                and cast(e.eventType as string) = :eventType))
        and (cast(:query as string) is null
             or lower(d.title) like lower(concat('%', cast(:query as string), '%')) escape '\\'
             or lower(d.originalFilename) like lower(concat('%', cast(:query as string), '%')) escape '\\'
             or lower(p.nome) like lower(concat('%', cast(:query as string), '%')) escape '\\'
             or lower(coalesce(p.diagnosticoInformado, ''))
                  like lower(concat('%', cast(:query as string), '%')) escape '\\'
             or lower(coalesce(p.diagnosticoValidado, ''))
                  like lower(concat('%', cast(:query as string), '%')) escape '\\'
             or lower(coalesce(p.tratamentoAtual, ''))
                  like lower(concat('%', cast(:query as string), '%')) escape '\\'
             or exists (
                  select e.id from ManualEvent e
                  where e.patient.id = p.id
                    and (lower(coalesce(e.title, ''))
                           like lower(concat('%', cast(:query as string), '%')) escape '\\'
                         or lower(coalesce(e.doctorComplement, ''))
                           like lower(concat('%', cast(:query as string), '%')) escape '\\'))
             or (:hasTreatmentEventTypes = true and exists (
                  select e.id from ManualEvent e
                  where e.patient.id = p.id
                    and cast(e.eventType as string) in (:treatmentEventTypes))))
      order by d.documentDate desc nulls last, d.createdAt desc, d.id asc
      """)
  Page<Document> searchForDoctor(
      @Param("doctorId") UUID doctorId,
      @Param("patientId") UUID patientId,
      @Param("query") String query,
      @Param("category") String category,
      @Param("status") String status,
      @Param("eventType") String eventType,
      @Param("hasTreatmentEventTypes") boolean hasTreatmentEventTypes,
      @Param("treatmentEventTypes") Collection<String> treatmentEventTypes,
      @Param("fromDate") LocalDate fromDate,
      @Param("toDate") LocalDate toDate,
      Pageable pageable);

  /**
   * Atomically claims the right to enqueue one received document. A stale
   * claim can be taken over, which makes complete-upload retryable after a
   * process crash while avoiding concurrent duplicate sends in normal use.
   */
  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query("""
      update Document d
      set d.enqueueClaimToken = :claimToken,
          d.enqueueClaimedAt = :claimedAt
      where d.id = :documentId
        and d.status = :receivedStatus
        and d.queuedAt is null
        and (d.enqueueClaimToken is null or d.enqueueClaimedAt < :staleBefore)
      """)
  int claimEnqueue(
      @Param("documentId") UUID documentId,
      @Param("claimToken") UUID claimToken,
      @Param("claimedAt") Instant claimedAt,
      @Param("staleBefore") Instant staleBefore,
      @Param("receivedStatus") DocumentStatus receivedStatus);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query("""
      update Document d
      set d.status = :queuedStatus,
          d.queuedAt = :queuedAt,
          d.enqueueClaimToken = null,
          d.enqueueClaimedAt = null
      where d.id = :documentId
        and d.enqueueClaimToken = :claimToken
        and d.queuedAt is null
      """)
  int markQueued(
      @Param("documentId") UUID documentId,
      @Param("claimToken") UUID claimToken,
      @Param("queuedAt") Instant queuedAt,
      @Param("queuedStatus") DocumentStatus queuedStatus);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query("""
      update Document d
      set d.enqueueClaimToken = null,
          d.enqueueClaimedAt = null
      where d.id = :documentId
        and d.enqueueClaimToken = :claimToken
        and d.queuedAt is null
      """)
  int releaseEnqueueClaim(
      @Param("documentId") UUID documentId,
      @Param("claimToken") UUID claimToken);

  /**
   * Stale pending uploads eligible for cleanup. The claim columns are shared
   * with enqueue claiming, but the states are disjoint: cleanup only claims
   * PENDING_UPLOAD rows, enqueue only claims RECEIVED rows.
   */
  @Query("""
      select d from Document d
      where d.status = :pendingStatus
        and d.uploadExpiresAt <= :cutoff
        and (d.enqueueClaimToken is null or d.enqueueClaimedAt < :staleBefore)
      order by d.uploadExpiresAt asc, d.id asc
      """)
  List<Document> findStalePendingUploads(
      @Param("pendingStatus") DocumentStatus pendingStatus,
      @Param("cutoff") Instant cutoff,
      @Param("staleBefore") Instant staleBefore,
      Pageable pageable);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query("""
      update Document d
      set d.enqueueClaimToken = :claimToken,
          d.enqueueClaimedAt = :claimedAt
      where d.id = :documentId
        and d.status = :pendingStatus
        and d.uploadExpiresAt <= :cutoff
        and (d.enqueueClaimToken is null or d.enqueueClaimedAt < :staleBefore)
      """)
  int claimPendingUploadCleanup(
      @Param("documentId") UUID documentId,
      @Param("claimToken") UUID claimToken,
      @Param("claimedAt") Instant claimedAt,
      @Param("cutoff") Instant cutoff,
      @Param("staleBefore") Instant staleBefore,
      @Param("pendingStatus") DocumentStatus pendingStatus);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query("""
      update Document d
      set d.status = :expiredStatus,
          d.enqueueClaimToken = null,
          d.enqueueClaimedAt = null
      where d.id = :documentId
        and d.status = :pendingStatus
        and d.enqueueClaimToken = :claimToken
      """)
  int expireClaimedPendingUpload(
      @Param("documentId") UUID documentId,
      @Param("claimToken") UUID claimToken,
      @Param("pendingStatus") DocumentStatus pendingStatus,
      @Param("expiredStatus") DocumentStatus expiredStatus);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query("""
      update Document d
      set d.enqueueClaimToken = null,
          d.enqueueClaimedAt = null
      where d.id = :documentId
        and d.status = :pendingStatus
        and d.enqueueClaimToken = :claimToken
      """)
  int releasePendingUploadCleanupClaim(
      @Param("documentId") UUID documentId,
      @Param("claimToken") UUID claimToken,
      @Param("pendingStatus") DocumentStatus pendingStatus);

  /**
   * Refreshing a presigned URL and cleanup claiming are mutually exclusive.
   * A stale cleanup lease may be taken over by the patient resume path.
   */
  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query("""
      update Document d
      set d.uploadExpiresAt = :uploadExpiresAt,
          d.enqueueClaimToken = null,
          d.enqueueClaimedAt = null
      where d.id = :documentId
        and d.status = :pendingStatus
        and (d.enqueueClaimToken is null or d.enqueueClaimedAt < :staleBefore)
      """)
  int refreshPendingUploadExpiry(
      @Param("documentId") UUID documentId,
      @Param("uploadExpiresAt") Instant uploadExpiresAt,
      @Param("staleBefore") Instant staleBefore,
      @Param("pendingStatus") DocumentStatus pendingStatus);

  /**
   * Completing an upload wins only if cleanup has not claimed the row (or
   * its lease is stale). This prevents cleanup deleting an object that the
   * API just accepted as RECEIVED.
   */
  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query("""
      update Document d
      set d.status = :receivedStatus,
          d.uploadedAt = :uploadedAt,
          d.storageEtag = :storageEtag,
          d.storageVersionId = :storageVersionId,
          d.enqueueClaimToken = null,
          d.enqueueClaimedAt = null
      where d.id = :documentId
        and d.status = :pendingStatus
        and (d.enqueueClaimToken is null or d.enqueueClaimedAt < :staleBefore)
      """)
  int markPendingUploadReceived(
      @Param("documentId") UUID documentId,
      @Param("uploadedAt") Instant uploadedAt,
      @Param("storageEtag") String storageEtag,
      @Param("storageVersionId") String storageVersionId,
      @Param("staleBefore") Instant staleBefore,
      @Param("pendingStatus") DocumentStatus pendingStatus,
      @Param("receivedStatus") DocumentStatus receivedStatus);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query("""
      update Document d
      set d.status = :expiredStatus,
          d.enqueueClaimToken = null,
          d.enqueueClaimedAt = null
      where d.id = :documentId
        and d.status = :pendingStatus
        and d.uploadExpiresAt < :now
        and (d.enqueueClaimToken is null or d.enqueueClaimedAt < :staleBefore)
      """)
  int expirePendingUploadIfUnclaimed(
      @Param("documentId") UUID documentId,
      @Param("now") Instant now,
      @Param("staleBefore") Instant staleBefore,
      @Param("pendingStatus") DocumentStatus pendingStatus,
      @Param("expiredStatus") DocumentStatus expiredStatus);

  /**
   * H8 reaper candidates: PROCESSING rows whose claim lease is stale
   * (worker timed out / OOM / message lost) and QUEUED rows whose message
   * should have been delivered long ago (lost or DLQ'd). Consent-active,
   * non-deleting patients only: revoked rows wait for re-consent requeue.
   */
  @Query("""
      select d from Document d join d.patient p
      where p.deletionRequestedAt is null
        and exists (
          select c.id from ConsentRecord c
          where c.patient = p and c.revogadoEm is null)
        and ((d.status = :processingStatus
              and (d.extractionClaimedAt is null
                   or d.extractionClaimedAt < :processingStaleBefore))
             or (d.status = :queuedStatus
                 and (d.queuedAt is null or d.queuedAt < :queuedStaleBefore)))
      order by d.updatedAt asc, d.id asc
      """)
  List<Document> findStaleExtractionCandidates(
      @Param("processingStatus") DocumentStatus processingStatus,
      @Param("queuedStatus") DocumentStatus queuedStatus,
      @Param("processingStaleBefore") Instant processingStaleBefore,
      @Param("queuedStaleBefore") Instant queuedStaleBefore,
      Pageable pageable);

  /** Atomically requeues one stale row; exactly one reaper wins. */
  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query("""
      update Document d
      set d.status = :queuedStatus,
          d.queuedAt = :now,
          d.extractionClaimToken = null,
          d.extractionClaimedAt = null
      where d.id = :documentId
        and d.extractionAttempts < :maxAttempts
        and ((d.status = :processingStatus
              and (d.extractionClaimedAt is null
                   or d.extractionClaimedAt < :processingStaleBefore))
             or (d.status = :queuedStatus
                 and (d.queuedAt is null or d.queuedAt < :queuedStaleBefore)))
      """)
  int claimStaleExtractionRequeue(
      @Param("documentId") UUID documentId,
      @Param("now") Instant now,
      @Param("processingStaleBefore") Instant processingStaleBefore,
      @Param("queuedStaleBefore") Instant queuedStaleBefore,
      @Param("maxAttempts") int maxAttempts,
      @Param("processingStatus") DocumentStatus processingStatus,
      @Param("queuedStatus") DocumentStatus queuedStatus);

  /** Terminal failure for a stale row that exhausted its attempts. */
  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query("""
      update Document d
      set d.status = :failedStatus,
          d.extractionError = :errorMessage,
          d.extractionClaimToken = null,
          d.extractionClaimedAt = null
      where d.id = :documentId
        and d.status = :processingStatus
        and d.extractionAttempts >= :maxAttempts
        and (d.extractionClaimedAt is null
             or d.extractionClaimedAt < :processingStaleBefore)
      """)
  int failStaleExtraction(
      @Param("documentId") UUID documentId,
      @Param("errorMessage") String errorMessage,
      @Param("processingStaleBefore") Instant processingStaleBefore,
      @Param("maxAttempts") int maxAttempts,
      @Param("processingStatus") DocumentStatus processingStatus,
      @Param("failedStatus") DocumentStatus failedStatus);
}
