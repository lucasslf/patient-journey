package br.com.oncotimeline.documents;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LabResultRepository extends JpaRepository<LabResult, UUID> {

  List<LabResult> findByDocumentIdOrderByParameterNameAsc(UUID documentId);

  List<LabResult> findByDocumentIdIn(Collection<UUID> documentIds);

  void deleteByDocumentId(UUID documentId);

  long countByPatientId(UUID patientId);

  void deleteByPatientId(UUID patientId);
}
