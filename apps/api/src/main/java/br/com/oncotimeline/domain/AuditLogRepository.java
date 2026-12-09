package br.com.oncotimeline.domain;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

  @Query(value = "SELECT id FROM audit_log WHERE patient_id = :patientId",
      nativeQuery = true)
  List<Long> findIdsByPatientId(@Param("patientId") UUID patientId);

  /**
   * M14: after purge deletes the patient (FK nulls patient_id), strip the
   * remaining linkable identifiers from that patient's audit rows: actor and
   * resource UUIDs and rule-identifying metadata keys. Action, timestamp,
   * result and count metadata remain. The V15 trigger allows only this
   * minimization shape.
   */
  @Modifying
  @Query(value = """
      UPDATE audit_log
         SET ator_id = NULL,
             resource_id = NULL,
             metadados = metadados - 'ruleCode' - 'termVersion'
       WHERE id IN (:ids) AND patient_id IS NULL
      """, nativeQuery = true)
  int anonymizeByIds(@Param("ids") List<Long> ids);
}
