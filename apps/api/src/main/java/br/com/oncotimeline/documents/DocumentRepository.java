package br.com.oncotimeline.documents;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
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
             or lower(d.title) like lower(concat('%', :query, '%')) escape '\\'
             or lower(d.originalFilename) like lower(concat('%', :query, '%')) escape '\\')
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
}
