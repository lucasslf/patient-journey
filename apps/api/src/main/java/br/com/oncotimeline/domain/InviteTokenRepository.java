package br.com.oncotimeline.domain;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InviteTokenRepository extends JpaRepository<InviteToken, UUID> {

  Optional<InviteToken> findByTokenHash(String tokenHash);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select i from InviteToken i where i.id = :id")
  Optional<InviteToken> findByIdForUpdate(@Param("id") UUID id);

  List<InviteToken> findByDoctorIdOrderByCriadoEmDesc(UUID doctorId);

  List<InviteToken> findByDoctorIdAndStatusOrderByCriadoEmDesc(UUID doctorId,
      InviteStatus status);

  long countByDoctorIdAndStatusAndExpiraEmAfter(UUID doctorId, InviteStatus status,
      Instant now);

  void deleteByPatientId(UUID patientId);
}
