package br.com.oncotimeline.domain;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PatientRepository extends JpaRepository<Patient, UUID> {

  Optional<Patient> findByUserId(UUID userId);

  /**
   * Privacy-mutation lock (M1): consent revoke/re-consent and deletion
   * serialize with discharge/relink, which already lock the patient row,
   * so precedence (revoke-first keeps the slot) cannot be raced.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select p from Patient p where p.user.id = :userId")
  Optional<Patient> findByUserIdForUpdate(@Param("userId") UUID userId);

  long countByDoctorId(UUID doctorId);

  /** Pilot slots: discharged patients no longer occupy a slot. */
  long countByDoctorIdAndDischargedAtIsNull(UUID doctorId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select p from Patient p where p.id = :id")
  Optional<Patient> findByIdForUpdate(@Param("id") UUID id);

  List<Patient> findByDeletionRequestedAtIsNotNullAndPurgeAfterLessThanEqualOrderByPurgeAfterAscIdAsc(
      Instant now, Pageable pageable);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query("""
      update Patient p
      set p.purgeStartedAt = :startedAt,
          p.version = p.version + 1
      where p.id = :patientId
        and p.deletionRequestedAt is not null
        and p.purgeAfter <= :startedAt
        and (p.purgeStartedAt is null or p.purgeStartedAt < :staleBefore)
      """)
  int claimPurge(
      @Param("patientId") UUID patientId,
      @Param("startedAt") Instant startedAt,
      @Param("staleBefore") Instant staleBefore);

  /**
   * Linked patients only. Name remains searchable so the doctor can see the
   * minimal blocked/archived placeholder. Clinical/dashboard fields are
   * searchable only while the patient is not discharged, consent is active,
   * and deletion was not requested; otherwise matching them would leak
   * through search.
   */
  @Query("""
      select p from Patient p
      where p.doctor.id = :doctorId
        and (cast(:query as string) is null
             or lower(p.nome) like lower(concat('%', cast(:query as string), '%')) escape '\\'
             or (p.dischargedAt is null
                 and p.deletionRequestedAt is null
                 and exists (
                   select c.id from ConsentRecord c
                   where c.patient = p and c.revogadoEm is null)
                 and (lower(p.cidade) like lower(concat('%', cast(:query as string), '%')) escape '\\'
                      or lower(coalesce(p.diagnosticoInformado, ''))
                           like lower(concat('%', cast(:query as string), '%')) escape '\\'
                      or lower(coalesce(p.diagnosticoValidado, ''))
                           like lower(concat('%', cast(:query as string), '%')) escape '\\'
                      or lower(coalesce(p.tratamentoAtual, ''))
                           like lower(concat('%', cast(:query as string), '%')) escape '\\')))
      order by lower(p.nome) asc, p.id asc
      """)
  Page<Patient> searchByDoctorId(
      @Param("doctorId") UUID doctorId,
      @Param("query") String query,
      Pageable pageable);
}
