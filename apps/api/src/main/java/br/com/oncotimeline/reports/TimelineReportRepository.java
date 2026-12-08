package br.com.oncotimeline.reports;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TimelineReportRepository extends JpaRepository<TimelineReport, UUID> {

  Optional<TimelineReport> findByIdAndDoctorId(UUID id, UUID doctorId);

  List<TimelineReport> findByPatientIdAndDoctorIdOrderByCreatedAtDescIdDesc(
      UUID patientId, UUID doctorId, Pageable pageable);

  /** Recent reports exclude consent-revoked/deletion-requested patients. */
  @Query("""
      select r from TimelineReport r join r.patient p
      where r.doctor.id = :doctorId
        and p.dischargedAt is null
        and p.deletionRequestedAt is null
        and exists (
          select c.id from ConsentRecord c
          where c.patient = p and c.revogadoEm is null)
      order by r.createdAt desc, r.id desc
      """)
  List<TimelineReport> findRecentAccessibleByDoctorId(
      @Param("doctorId") UUID doctorId, Pageable pageable);

  @Query("""
      select count(r) from TimelineReport r join r.patient p
      where r.doctor.id = :doctorId
        and p.dischargedAt is null
        and p.deletionRequestedAt is null
        and exists (
          select c.id from ConsentRecord c
          where c.patient = p and c.revogadoEm is null)
      """)
  long countAccessibleByDoctorId(@Param("doctorId") UUID doctorId);

  long countByPatientIdAndDoctorId(UUID patientId, UUID doctorId);

  long countByDoctorId(UUID doctorId);

  void deleteByPatientId(UUID patientId);
}
