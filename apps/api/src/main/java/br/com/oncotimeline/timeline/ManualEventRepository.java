package br.com.oncotimeline.timeline;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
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

  long countByPatientId(UUID patientId);

  void deleteByPatientId(UUID patientId);

  long countByPatientIdAndDoctorComplementIsNull(UUID patientId);

  Optional<ManualEvent> findFirstByPatientIdOrderByUpdatedAtDescIdDesc(UUID patientId);

  /**
   * Doctor event search, always scoped to linked patients. Free text matches
   * event title/complement, patient name, diagnosis, or current treatment;
   * treatment terms are translated by the service into recorded event types.
   */
  @Query("""
      select e from ManualEvent e join e.patient p
      where p.doctor.id = :doctorId
        and p.dischargedAt is null
        and p.deletionRequestedAt is null
        and exists (
          select c.id from ConsentRecord c
          where c.patient = p and c.revogadoEm is null)
        and (:patientId is null or p.id = :patientId)
        and (:eventType is null or cast(e.eventType as string) = :eventType)
        and (cast(:fromDate as date) is null or e.eventDate >= :fromDate)
        and (cast(:toDate as date) is null or e.eventDate <= :toDate)
        and (cast(:query as string) is null
             or lower(coalesce(e.title, ''))
                  like lower(concat('%', cast(:query as string), '%')) escape '\\'
             or lower(coalesce(e.doctorComplement, ''))
                  like lower(concat('%', cast(:query as string), '%')) escape '\\'
             or lower(p.nome) like lower(concat('%', cast(:query as string), '%')) escape '\\'
             or lower(coalesce(p.diagnosticoInformado, ''))
                  like lower(concat('%', cast(:query as string), '%')) escape '\\'
             or lower(coalesce(p.diagnosticoValidado, ''))
                  like lower(concat('%', cast(:query as string), '%')) escape '\\'
             or lower(coalesce(p.tratamentoAtual, ''))
                  like lower(concat('%', cast(:query as string), '%')) escape '\\'
             or (:hasTreatmentEventTypes = true
                 and cast(e.eventType as string) in (:treatmentEventTypes)))
      order by e.eventDate desc, e.createdAt desc, e.id asc
      """)
  Page<ManualEvent> searchForDoctor(
      @Param("doctorId") UUID doctorId,
      @Param("patientId") UUID patientId,
      @Param("query") String query,
      @Param("eventType") String eventType,
      @Param("hasTreatmentEventTypes") boolean hasTreatmentEventTypes,
      @Param("treatmentEventTypes") Collection<String> treatmentEventTypes,
      @Param("fromDate") LocalDate fromDate,
      @Param("toDate") LocalDate toDate,
      Pageable pageable);
}
