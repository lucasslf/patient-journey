package br.com.oncotimeline.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConsentRecordRepository extends JpaRepository<ConsentRecord, UUID> {

  Optional<ConsentRecord> findByPatientIdAndRevogadoEmIsNull(UUID patientId);

  boolean existsByPatientIdAndRevogadoEmIsNull(UUID patientId);

  List<ConsentRecord> findByPatientIdOrderByConcedidoEmAscIdAsc(UUID patientId);

  void deleteByPatientId(UUID patientId);
}
