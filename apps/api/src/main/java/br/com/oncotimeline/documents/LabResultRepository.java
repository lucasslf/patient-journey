package br.com.oncotimeline.documents;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LabResultRepository extends JpaRepository<LabResult, UUID> {

  List<LabResult> findByDocumentIdOrderByParameterNameAsc(UUID documentId);

  List<LabResult> findByDocumentIdIn(Collection<UUID> documentIds);

  void deleteByDocumentId(UUID documentId);

  long countByPatientId(UUID patientId);

  void deleteByPatientId(UUID patientId);

  /** Newer non-critical result for the same parameter (M9 stale guard). */
  @Query("""
      select count(r) > 0 from LabResult r
      where r.patient.id = :patientId
        and r.parameterCode = :parameterCode
        and r.unit = :unit
        and r.comparator = '='
        and r.valueNumeric >= :threshold
        and r.resultDate > :resultDate
      """)
  boolean existsNewerNonCritical(
      @Param("patientId") UUID patientId,
      @Param("parameterCode") String parameterCode,
      @Param("unit") String unit,
      @Param("threshold") BigDecimal threshold,
      @Param("resultDate") LocalDate resultDate);
}
