package br.com.oncotimeline.alerts;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LabAlertRepository extends JpaRepository<LabAlert, UUID> {

  List<LabAlert> findByDocumentIdAndStatusInOrderByCreatedAtDescIdDesc(
      UUID documentId, Collection<LabAlertStatus> statuses);

  List<LabAlert> findByDocumentIdOrderByCreatedAtDescIdDesc(UUID documentId, Pageable pageable);

  @Query("""
      select a from LabAlert a
      where a.patient.id = :patientId
        and (:status is null or cast(a.status as string) = :status)
      order by case when cast(a.status as string) = 'ACTIVE' then 0
                    when cast(a.status as string) = 'ACKNOWLEDGED' then 1
                    else 2 end,
               a.createdAt desc, a.id desc
      """)
  List<LabAlert> findForPatient(
      @Param("patientId") UUID patientId, @Param("status") String status, Pageable pageable);

  long countByPatientIdAndStatus(UUID patientId, LabAlertStatus status);

  long countByDocumentIdAndStatus(UUID documentId, LabAlertStatus status);

  void deleteByPatientId(UUID patientId);
}
