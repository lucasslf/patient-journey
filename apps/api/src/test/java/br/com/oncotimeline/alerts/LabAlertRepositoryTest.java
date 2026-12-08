package br.com.oncotimeline.alerts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import br.com.oncotimeline.documents.Document;
import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.DocumentRepository;
import br.com.oncotimeline.documents.DocumentStatus;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.PapelUsuario;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.SexoPaciente;
import br.com.oncotimeline.domain.User;
import br.com.oncotimeline.domain.UserRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

/** Repository/migration tests for V7 lab alerts against real PostgreSQL in CI. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = Replace.NONE)
@ActiveProfiles("test")
class LabAlertRepositoryTest {

  @Autowired
  private UserRepository userRepository;
  @Autowired
  private DoctorRepository doctorRepository;
  @Autowired
  private PatientRepository patientRepository;
  @Autowired
  private DocumentRepository documentRepository;
  @Autowired
  private LabAlertRepository labAlertRepository;

  @Test
  void storesAlertAndCountsActiveForPatientAndDocument() {
    Patient patient = createPatient("dra.alerts@teste.br", "patient.alerts@teste.br");
    Document document = createDocument(patient);
    LabAlert alert = labAlertRepository.saveAndFlush(alert(patient, document));

    assertEquals(1, labAlertRepository.countByPatientIdAndStatus(
        patient.getId(), LabAlertStatus.ACTIVE));
    assertEquals(1, labAlertRepository.countByDocumentIdAndStatus(
        document.getId(), LabAlertStatus.ACTIVE));
    assertEquals(alert.getId(), labAlertRepository
        .findForPatient(patient.getId(), LabAlertStatus.ACTIVE.name(), PageRequest.of(0, 10))
        .get(0).getId());
  }

  @Test
  void migrationRejectsDuplicateOpenAlertForDocumentRule() {
    Patient patient = createPatient("dra.alertdup@teste.br", "patient.alertdup@teste.br");
    Document document = createDocument(patient);
    labAlertRepository.saveAndFlush(alert(patient, document));

    assertThrows(DataIntegrityViolationException.class,
        () -> labAlertRepository.saveAndFlush(alert(patient, document)));
  }

  @Test
  void migrationRejectsAlertForUnlinkedDoctor() {
    Patient patient = createPatient("dra.alertlink@teste.br", "patient.alertlink@teste.br");
    Patient otherPatient = createPatient("dra.alertother@teste.br", "patient.alertother@teste.br");
    Document document = createDocument(patient);
    LabAlert mismatched = alert(patient, document);
    mismatched.setDoctor(otherPatient.getDoctor());

    assertThrows(DataIntegrityViolationException.class,
        () -> labAlertRepository.saveAndFlush(mismatched));
  }

  private LabAlert alert(Patient patient, Document document) {
    LabAlert alert = new LabAlert();
    alert.setPatient(patient);
    alert.setDoctor(patient.getDoctor());
    alert.setDocument(document);
    alert.setRuleCode("neutrophils_low");
    alert.setParameterCode("neutrophils");
    alert.setParameterName("Segmentados");
    alert.setValueNumeric(new BigDecimal("850"));
    alert.setComparator("=");
    alert.setUnit("/µL");
    alert.setThresholdNumeric(new BigDecimal("1000"));
    alert.setStatus(LabAlertStatus.ACTIVE);
    alert.setSourceState(LabAlertSourceState.EXTRACTED);
    return alert;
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

  private Document createDocument(Patient patient) {
    Document document = new Document();
    document.setPatient(patient);
    document.setTitle("Hemograma");
    document.setCategory(DocumentCategory.LABORATORY);
    document.setDocumentDate(LocalDate.of(2026, 4, 18));
    document.setOriginalFilename("hemograma.pdf");
    document.setContentType("application/pdf");
    document.setSizeBytes(1234);
    document.setStorageKey("documents/" + UUID.randomUUID() + "/original.pdf");
    document.setStatus(DocumentStatus.EXTRACTED);
    document.setUploadExpiresAt(Instant.now().plusSeconds(600));
    document.setUploadedAt(Instant.now());
    document.setQueuedAt(Instant.now());
    document.setExtractedAt(Instant.now());
    return documentRepository.saveAndFlush(document);
  }
}
