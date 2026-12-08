package br.com.oncotimeline.domain;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PatientRepository extends JpaRepository<Patient, UUID> {

  Optional<Patient> findByUserId(UUID userId);

  long countByDoctorId(UUID doctorId);

  /**
   * Linked patients only. The free-text predicate intentionally covers the
   * dashboard/profile fields a doctor may search (name, city, informed or
   * validated diagnosis, current treatment); it never crosses doctor scope.
   */
  @Query("""
      select p from Patient p
      where p.doctor.id = :doctorId
        and (cast(:query as string) is null
             or lower(p.nome) like lower(concat('%', :query, '%')) escape '\\'
             or lower(p.cidade) like lower(concat('%', :query, '%')) escape '\\'
             or lower(coalesce(p.diagnosticoInformado, ''))
                  like lower(concat('%', :query, '%')) escape '\\'
             or lower(coalesce(p.diagnosticoValidado, ''))
                  like lower(concat('%', :query, '%')) escape '\\'
             or lower(coalesce(p.tratamentoAtual, ''))
                  like lower(concat('%', :query, '%')) escape '\\')
      order by lower(p.nome) asc, p.id asc
      """)
  Page<Patient> searchByDoctorId(
      @Param("doctorId") UUID doctorId,
      @Param("query") String query,
      Pageable pageable);
}
