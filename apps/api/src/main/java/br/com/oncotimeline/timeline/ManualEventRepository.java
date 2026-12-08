package br.com.oncotimeline.timeline;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ManualEventRepository extends JpaRepository<ManualEvent, UUID> {

  Page<ManualEvent> findByPatientIdOrderByEventDateAscCreatedAtAscIdAsc(
      UUID patientId, Pageable pageable);

  @Query("""
      select e from ManualEvent e
      where e.patient.id = :patientId
        and (:eventType is null or cast(e.eventType as string) = :eventType)
        and (cast(:fromDate as date) is null or e.eventDate >= :fromDate)
        and (cast(:toDate as date) is null or e.eventDate <= :toDate)
      order by e.eventDate asc, e.createdAt asc, e.id asc
      """)
  List<ManualEvent> findTimelineEvents(
      @Param("patientId") UUID patientId,
      @Param("eventType") String eventType,
      @Param("fromDate") LocalDate fromDate,
      @Param("toDate") LocalDate toDate,
      Pageable pageable);

  @Query("""
      select count(e) from ManualEvent e
      where e.patient.id = :patientId
        and (:eventType is null or cast(e.eventType as string) = :eventType)
        and (cast(:fromDate as date) is null or e.eventDate >= :fromDate)
        and (cast(:toDate as date) is null or e.eventDate <= :toDate)
      """)
  long countTimelineEvents(
      @Param("patientId") UUID patientId,
      @Param("eventType") String eventType,
      @Param("fromDate") LocalDate fromDate,
      @Param("toDate") LocalDate toDate);
}
