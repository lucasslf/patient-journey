package br.com.oncotimeline.reports;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TimelineReportRepository extends JpaRepository<TimelineReport, UUID> {

  Optional<TimelineReport> findByIdAndDoctorId(UUID id, UUID doctorId);

  List<TimelineReport> findByPatientIdAndDoctorIdOrderByCreatedAtDescIdDesc(
      UUID patientId, UUID doctorId, Pageable pageable);

  List<TimelineReport> findByDoctorIdOrderByCreatedAtDescIdDesc(
      UUID doctorId, Pageable pageable);

  long countByPatientIdAndDoctorId(UUID patientId, UUID doctorId);

  long countByDoctorId(UUID doctorId);
}
