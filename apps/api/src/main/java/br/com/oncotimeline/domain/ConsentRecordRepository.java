package br.com.oncotimeline.domain;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConsentRecordRepository extends JpaRepository<ConsentRecord, UUID> {

  Optional<ConsentRecord> findByPatientIdAndRevogadoEmIsNull(UUID patientId);
}
