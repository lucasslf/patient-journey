package br.com.oncotimeline.reports;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.PapelUsuario;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.SexoPaciente;
import br.com.oncotimeline.domain.User;
import br.com.oncotimeline.domain.UserRepository;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

/** Repository/migration tests for V8 timeline reports against real PostgreSQL in CI. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = Replace.NONE)
@ActiveProfiles("test")
class TimelineReportRepositoryTest {

  @Autowired private UserRepository userRepository;
  @Autowired private DoctorRepository doctorRepository;
  @Autowired private PatientRepository patientRepository;
  @Autowired private TimelineReportRepository reportRepository;

  @Test
  void storesDraftAndListsOnlyForLinkedDoctor() {
    Patient patient = createPatient("dra.report@teste.br", "patient.report@teste.br");
    TimelineReport report = reportRepository.saveAndFlush(report(patient));

    assertEquals(report.getId(), reportRepository
        .findByPatientIdAndDoctorIdOrderByCreatedAtDescIdDesc(
            patient.getId(), patient.getDoctor().getId(), PageRequest.of(0, 10))
        .get(0).getId());
    assertEquals(1, reportRepository.countByPatientIdAndDoctorId(
        patient.getId(), patient.getDoctor().getId()));
  }

  @Test
  void migrationRejectsReportForUnlinkedDoctor() {
    Patient patient = createPatient("dra.reportlink@teste.br", "patient.reportlink@teste.br");
    Patient other = createPatient("dra.reportother@teste.br", "patient.reportother@teste.br");
    TimelineReport mismatched = report(patient);
    mismatched.setDoctor(other.getDoctor());

    assertThrows(DataIntegrityViolationException.class,
        () -> reportRepository.saveAndFlush(mismatched));
  }

  private TimelineReport report(Patient patient) {
    TimelineReport report = new TimelineReport();
    report.setPatient(patient);
    report.setDoctor(patient.getDoctor());
    report.setPeriodStart(LocalDate.of(2026, 4, 1));
    report.setPeriodEnd(LocalDate.of(2026, 4, 30));
    report.setTitle("Relatório da linha do tempo");
    report.setGeneratedContent("Texto gerado");
    report.setEditedContent("Texto gerado");
    report.setSourceSnapshot("{\"items\":[]}");
    return report;
  }

  private Patient createPatient(String doctorEmail, String patientEmail) {
    User doctorUser = new User();
    doctorUser.setEmail(doctorEmail);
    doctorUser.setSenhaHash("hash");
    doctorUser.setPapel(PapelUsuario.MEDICO);
    doctorUser.setAtivo(true);
    userRepository.save(doctorUser);
    Doctor doctor = new Doctor();
    doctor.setUser(doctorUser);
    doctor.setNome("Dra. Teste");
    doctor.setCrm("123456");
    doctor.setCrmUf("BA");
    doctorRepository.save(doctor);

    User patientUser = new User();
    patientUser.setEmail(patientEmail);
    patientUser.setSenhaHash("hash");
    patientUser.setPapel(PapelUsuario.PACIENTE);
    patientUser.setAtivo(true);
    userRepository.save(patientUser);
    Patient patient = new Patient();
    patient.setUser(patientUser);
    patient.setDoctor(doctor);
    patient.setNome("Maria Silva");
    patient.setDataNascimento(LocalDate.of(1978, 4, 12));
    patient.setSexo(SexoPaciente.FEMININO);
    patient.setTelefone("(71) 99999-0000");
    patient.setCidade("Salvador");
    return patientRepository.save(patient);
  }
}
