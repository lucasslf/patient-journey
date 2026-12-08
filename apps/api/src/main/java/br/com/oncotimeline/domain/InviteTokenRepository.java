package br.com.oncotimeline.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InviteTokenRepository extends JpaRepository<InviteToken, UUID> {

  Optional<InviteToken> findByTokenHash(String tokenHash);

  List<InviteToken> findByDoctorIdOrderByCriadoEmDesc(UUID doctorId);

  List<InviteToken> findByDoctorIdAndStatusOrderByCriadoEmDesc(UUID doctorId,
      InviteStatus status);

  long countByDoctorIdAndStatusAndExpiraEmAfter(UUID doctorId, InviteStatus status,
      Instant now);

  void deleteByPatientId(UUID patientId);
}
