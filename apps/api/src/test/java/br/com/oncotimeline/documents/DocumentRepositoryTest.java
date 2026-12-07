package br.com.oncotimeline.documents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

/**
 * Repository/migration tests against real PostgreSQL in CI. The schema comes
 * from Flyway, including V3 documents/lab_results.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = Replace.NONE)
@ActiveProfiles("test")
class DocumentRepositoryTest {

  @Autowired
  private UserRepository userRepository;
  @Autowired
  private DoctorRepository doctorRepository;
  @Autowired
  private PatientRepository patientRepository;
  @Autowired
  private DocumentRepository documentRepository;
  @Autowired
  private LabResultRepository labResultRepository;

  @Test
  void searchesOwnDocumentsAndStoresNormalizedLabResult() {
    Patient patient = createPatient("dra.documents@teste.br", "patient.documents@teste.br");
    Document document = createDocument(patient, "Hemograma completo");
    LabResult result = new LabResult();
    result.setDocument(document);
    result.setPatient(patient);
    result.setParameterCode("neutrophils");
    result.setParameterName("Segmentados");
    result.setValueNumeric(new BigDecimal("850"));
    result.setUnit("/µL");
    result.setResultDate(LocalDate.of(2026, 4, 18));
    labResultRepository.saveAndFlush(result);

    var page = documentRepository.searchByPatientId(
        patient.getId(), "hemograma", DocumentCategory.LABORATORY.name(), null,
        LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30), PageRequest.of(0, 10));

    assertEquals(1, page.getTotalElements());
    assertEquals(document.getId(), page.getContent().get(0).getId());
    assertEquals("neutrophils",
        labResultRepository.findByDocumentIdOrderByParameterNameAsc(document.getId())
            .get(0).getParameterCode());
  }

  @Test
  void enqueueClaimIsAtomicAndMarkQueuedClearsClaim() {
    Patient patient = createPatient("dra.claim@teste.br", "patient.claim@teste.br");
    Document document = createDocument(patient, "Hemograma");
    document.setStatus(DocumentStatus.RECEIVED);
    document.setUploadedAt(Instant.now());
    documentRepository.saveAndFlush(document);

    UUID firstClaim = UUID.randomUUID();
    UUID secondClaim = UUID.randomUUID();
    Instant now = Instant.now();
    assertEquals(1, documentRepository.claimEnqueue(
        document.getId(), firstClaim, now, now.minusSeconds(120), DocumentStatus.RECEIVED));
    assertEquals(0, documentRepository.claimEnqueue(
        document.getId(), secondClaim, now, now.minusSeconds(120), DocumentStatus.RECEIVED));
    assertEquals(1, documentRepository.markQueued(
        document.getId(), firstClaim, now, DocumentStatus.QUEUED));

    Document queued = documentRepository.findById(document.getId()).orElseThrow();
    assertEquals(DocumentStatus.QUEUED, queued.getStatus());
    assertTrue(queued.getQueuedAt() != null);
    assertEquals(null, queued.getEnqueueClaimToken());
  }

  @Test
  void migrationRejectsOversizedDocument() {
    Patient patient = createPatient("dra.constraints@teste.br", "patient.constraints@teste.br");
    Document oversized = newDocument(patient, "Too large");
    oversized.setSizeBytes(26_214_401);

    assertThrows(DataIntegrityViolationException.class,
        () -> documentRepository.saveAndFlush(oversized));
  }

  @Test
  void migrationRejectsMismatchedLabPatient() {
    Patient patient = createPatient("dra.mismatch@teste.br", "patient.mismatch@teste.br");
    Patient otherPatient = createPatient("dra.other@teste.br", "patient.other@teste.br");
    Document document = createDocument(patient, "Hemograma");
    LabResult mismatched = new LabResult();
    mismatched.setDocument(document);
    mismatched.setPatient(otherPatient);
    mismatched.setParameterCode("hemoglobin");
    mismatched.setParameterName("Hemoglobina");
    mismatched.setValueNumeric(new BigDecimal("6.8"));
    mismatched.setUnit("g/dL");

    assertThrows(DataIntegrityViolationException.class,
        () -> labResultRepository.saveAndFlush(mismatched));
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

  private Document createDocument(Patient patient, String title) {
    return documentRepository.saveAndFlush(newDocument(patient, title));
  }

  private Document newDocument(Patient patient, String title) {
    Document document = new Document();
    document.setPatient(patient);
    document.setTitle(title);
    document.setCategory(DocumentCategory.LABORATORY);
    document.setDocumentDate(LocalDate.of(2026, 4, 18));
    document.setOriginalFilename("hemograma.pdf");
    document.setContentType("application/pdf");
    document.setSizeBytes(1234);
    document.setStorageKey("documents/" + UUID.randomUUID() + "/original.pdf");
    document.setStatus(DocumentStatus.PENDING_UPLOAD);
    document.setUploadExpiresAt(Instant.now().plusSeconds(600));
    return document;
  }
}
