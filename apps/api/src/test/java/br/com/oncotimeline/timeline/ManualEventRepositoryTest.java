package br.com.oncotimeline.timeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import br.com.oncotimeline.documents.Document;
import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.DocumentRepository;
import br.com.oncotimeline.documents.DocumentStatus;
import br.com.oncotimeline.domain.ConsentRecord;
import br.com.oncotimeline.domain.ConsentRecordRepository;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.PapelUsuario;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.SexoPaciente;
import br.com.oncotimeline.domain.User;
import br.com.oncotimeline.domain.UserRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

/** Repository/migration tests against real PostgreSQL in CI (Flyway V5). */
@DataJpaTest
@AutoConfigureTestDatabase(replace = Replace.NONE)
@ActiveProfiles("test")
class ManualEventRepositoryTest {

  @Autowired
  private UserRepository userRepository;
  @Autowired
  private DoctorRepository doctorRepository;
  @Autowired
  private PatientRepository patientRepository;
  @Autowired
  private ManualEventRepository manualEventRepository;
  @Autowired
  private DocumentRepository documentRepository;
  @Autowired
  private ConsentRecordRepository consentRecordRepository;

  @Test
  void timelineQueriesFilterPeriodAndExcludePendingOrUndatedDocuments() {
    Patient patient = createPatient("dra.timeline@teste.br", "patient.timeline@teste.br");
    ManualEvent biopsy = event(patient, ManualEventType.BIOPSY, LocalDate.of(2026, 4, 18));
    manualEventRepository.saveAndFlush(biopsy);
    manualEventRepository.saveAndFlush(
        event(patient, ManualEventType.SURGERY, LocalDate.of(2026, 6, 1)));

    Document confirmed = document(patient, "Hemograma", DocumentStatus.CONFIRMED,
        LocalDate.of(2026, 4, 18));
    documentRepository.saveAndFlush(confirmed);
    documentRepository.saveAndFlush(document(patient, "Pendente",
        DocumentStatus.PENDING_UPLOAD, LocalDate.of(2026, 4, 19)));
    documentRepository.saveAndFlush(document(patient, "Sem data",
        DocumentStatus.CONFIRMED, null));

    var events = manualEventRepository.findTimelineEvents(
        patient.getId(), ManualEventType.BIOPSY.name(),
        LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30), PageRequest.of(0, 10));
    var documents = documentRepository.findTimelineDocuments(
        patient.getId(), null, LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30),
        PageRequest.of(0, 10));

    assertEquals(1, events.size());
    assertEquals(biopsy.getId(), events.get(0).getId());
    assertEquals(1, documents.size());
    assertEquals(confirmed.getId(), documents.get(0).getId());
    assertEquals(1, manualEventRepository.countTimelineEvents(
        patient.getId(), null, LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30)));
    assertEquals(1, documentRepository.countTimelineDocuments(
        patient.getId(), null, LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30)));
  }

  @Test
  void doctorSearchIsLinkedOnlyAndMatchesDiagnosisTreatmentAndEventType() {
    Patient patient = createPatient("dra.search@teste.br", "patient.search@teste.br");
    patient.setDiagnosticoValidado("Carcinoma ductal invasivo");
    patient.setTratamentoAtual("Quimioterapia adjuvante");
    patientRepository.saveAndFlush(patient);
    Patient otherPatient = createPatient("dra.search-other@teste.br",
        "patient.search-other@teste.br");
    otherPatient.setDiagnosticoValidado("Carcinoma ductal invasivo");
    otherPatient.setTratamentoAtual("Quimioterapia adjuvante");
    patientRepository.saveAndFlush(otherPatient);

    Document document = document(patient, "Hemograma", DocumentStatus.CONFIRMED,
        LocalDate.of(2026, 4, 18));
    document.setDoctorRelevant(true);
    document.setIncludeInReport(true);
    documentRepository.saveAndFlush(document);
    documentRepository.saveAndFlush(document(otherPatient, "Hemograma",
        DocumentStatus.CONFIRMED, LocalDate.of(2026, 4, 18)));
    ManualEvent chemotherapy = event(patient, ManualEventType.CHEMOTHERAPY,
        LocalDate.of(2026, 5, 1));
    chemotherapy.setTitle("Ciclo 1");
    manualEventRepository.saveAndFlush(chemotherapy);
    manualEventRepository.saveAndFlush(event(otherPatient, ManualEventType.CHEMOTHERAPY,
        LocalDate.of(2026, 5, 1)));

    UUID doctorId = patient.getDoctor().getId();
    var documents = documentRepository.searchForDoctor(
        doctorId, null, "carcinoma", null, null, ManualEventType.CHEMOTHERAPY.name(),
        true, List.of(ManualEventType.CHEMOTHERAPY.name()), null, null,
        PageRequest.of(0, 10));
    var events = manualEventRepository.searchForDoctor(
        doctorId, null, "quimioterapia", null, true,
        List.of(ManualEventType.CHEMOTHERAPY.name()), null, null, PageRequest.of(0, 10));

    assertEquals(1, documents.getTotalElements());
    assertEquals(document.getId(), documents.getContent().get(0).getId());
    assertEquals(true, documents.getContent().get(0).isDoctorRelevant());
    assertEquals(true, documents.getContent().get(0).isIncludeInReport());
    assertEquals(1, events.getTotalElements());
    assertEquals(chemotherapy.getId(), events.getContent().get(0).getId());
  }

  @Test
  void migrationRejectsBlankTitle() {
    Patient patient = createPatient("dra.eventconstraints@teste.br",
        "patient.eventconstraints@teste.br");
    ManualEvent blankTitle = event(patient, ManualEventType.PROCEDURE,
        LocalDate.of(2026, 4, 18));
    blankTitle.setTitle("   ");
    assertThrows(DataIntegrityViolationException.class,
        () -> manualEventRepository.saveAndFlush(blankTitle));
  }

  @Test
  void migrationRejectsUnpairedDoctorComplement() {
    Patient patient = createPatient("dra.complementconstraints@teste.br",
        "patient.complementconstraints@teste.br");
    ManualEvent unpaired = event(patient, ManualEventType.CHEMOTHERAPY,
        LocalDate.of(2026, 5, 1));
    unpaired.setDoctorComplement("Ciclo 1");
    assertThrows(DataIntegrityViolationException.class,
        () -> manualEventRepository.saveAndFlush(unpaired));
  }

  private ManualEvent event(Patient patient, ManualEventType type, LocalDate date) {
    ManualEvent event = new ManualEvent();
    event.setPatient(patient);
    event.setEventType(type);
    event.setEventDate(date);
    return event;
  }

  private Document document(
      Patient patient, String title, DocumentStatus status, LocalDate date) {
    Document document = new Document();
    document.setPatient(patient);
    document.setTitle(title);
    document.setCategory(DocumentCategory.LABORATORY);
    document.setDocumentDate(date);
    document.setOriginalFilename("exame.pdf");
    document.setContentType("application/pdf");
    document.setSizeBytes(1234);
    document.setStorageKey("documents/" + UUID.randomUUID() + "/original.pdf");
    document.setStatus(status);
    document.setUploadExpiresAt(Instant.now().plusSeconds(600));
    if (status != DocumentStatus.PENDING_UPLOAD) {
      document.setUploadedAt(Instant.now());
      document.setQueuedAt(Instant.now());
      document.setExtractedAt(Instant.now());
    }
    return document;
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
    Patient saved = patientRepository.save(patient);
    ConsentRecord consent = new ConsentRecord();
    consent.setPatient(saved);
    consent.setVersaoTermo("2026-12-08-v2");
    consent.setTextoHash("hash");
    consent.setConcedidoEm(Instant.now());
    consentRecordRepository.save(consent);
    return saved;
  }
}
