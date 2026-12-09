package br.com.oncotimeline.alerts;

import java.math.BigDecimal;
import java.time.LocalDate;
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

  java.util.Optional<LabAlert>
      findFirstByDocumentIdAndRuleCodeAndStatusOrderByResolvedAtDescIdDesc(
          UUID documentId, String ruleCode, LabAlertStatus status);

  /** Same exam uploaded twice: identical open alert on another document (M9). */
  boolean existsByPatientIdAndRuleCodeAndValueNumericAndComparatorAndUnitAndResultDateAndStatusInAndDocumentIdNot(
      UUID patientId, String ruleCode, BigDecimal valueNumeric, String comparator,
      String unit, LocalDate resultDate, Collection<LabAlertStatus> statuses,
      UUID documentId);

  /** Badge count deduped by exam fingerprint (M9). */
  @Query(value = """
      SELECT count(*) FROM (
        SELECT DISTINCT rule_code, value_numeric, comparator, unit, result_date
          FROM lab_alerts
         WHERE patient_id = :patientId AND status = 'ACTIVE') d
      """, nativeQuery = true)
  long countDistinctActiveForPatient(@Param("patientId") UUID patientId);

  long countByDocumentIdAndStatus(UUID documentId, LabAlertStatus status);

  void deleteByPatientId(UUID patientId);
}
