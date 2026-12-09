package br.com.oncotimeline.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;

/**
 * Adversarial batch 1 repository tests against real PostgreSQL in CI:
 * H1 fifth-slot registration consuming its invite, and H2 optimistic
 * locking so stale Patient writers cannot undo discharge/deletion.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = Replace.NONE)
@ActiveProfiles("test")
class PatientRepositoryTest {

  @Autowired private UserRepository userRepository;
  @Autowired private DoctorRepository doctorRepository;
  @Autowired private PatientRepository patientRepository;
  @Autowired private InviteTokenRepository inviteTokenRepository;

  @PersistenceContext private EntityManager entityManager;

  @Test
  void fifthPatientRegistersByConsumingPendingInvite() {
    Doctor doctor = createDoctor("dra.slot5@teste.br");
    for (int i = 1; i <= 4; i++) {
      createPatient(doctor, "slot5.patient" + i + "@teste.br");
    }
    InviteToken invite = createPendingInvite(doctor, "slot5-invite-hash");

    entityManager.createNativeQuery(
            "select set_config('app.consuming_invite_id', :inviteId, true)")
        .setParameter("inviteId", invite.getId().toString())
        .getSingleResult();
    Patient fifth = patient(doctor, "slot5.patient5@teste.br");
    patientRepository.saveAndFlush(fifth);
    entityManager.createNativeQuery(
            "select set_config('app.consuming_invite_id', '', true)")
        .getSingleResult();

    invite.setStatus(InviteStatus.ACEITO);
    invite.setPatient(fifth);
    invite.setUsadoEm(Instant.now());
    inviteTokenRepository.saveAndFlush(invite);

    assertEquals(5, patientRepository.countByDoctorIdAndDischargedAtIsNull(doctor.getId()));
  }

  @Test
  void directPatientInsertStillCountsPendingInvite() {
    Doctor doctor = createDoctor("dra.slotdirect@teste.br");
    for (int i = 1; i <= 4; i++) {
      createPatient(doctor, "slotdirect.patient" + i + "@teste.br");
    }
    createPendingInvite(doctor, "slotdirect-invite-hash");

    Patient direct = patient(doctor, "slotdirect.patient5@teste.br");
    assertThrows(DataIntegrityViolationException.class,
        () -> patientRepository.saveAndFlush(direct));
  }

  @Test
  void sixthPatientRejectedEvenWithConsumingMarker() {
    Doctor doctor = createDoctor("dra.slot6@teste.br");
    for (int i = 1; i <= 5; i++) {
      createPatient(doctor, "slot6.patient" + i + "@teste.br");
    }

    // A marker naming a non-existent invite must not exempt the insert.
    entityManager.createNativeQuery(
            "select set_config('app.consuming_invite_id', :inviteId, true)")
        .setParameter("inviteId", UUID.randomUUID().toString())
        .getSingleResult();
    Patient sixth = patient(doctor, "slot6.patient6@teste.br");
    assertThrows(DataIntegrityViolationException.class,
        () -> patientRepository.saveAndFlush(sixth));
  }

  @Test
  void staleProfileUpdateCannotUndoDeletionRequest() {
    Doctor doctor = createDoctor("dra.versiondelete@teste.br");
    Patient created = createPatient(doctor, "versiondelete.patient@teste.br");
    UUID patientId = created.getId();
    entityManager.flush();
    entityManager.clear();

    Patient staleProfile = patientRepository.findById(patientId).orElseThrow();
    entityManager.clear();

    Patient deletion = patientRepository.findById(patientId).orElseThrow();
    deletion.setDeletionRequestedAt(Instant.now());
    deletion.setPurgeAfter(Instant.now().plusSeconds(30L * 24 * 3600));
    patientRepository.saveAndFlush(deletion);
    entityManager.clear();

    staleProfile.setTratamentoAtual("Tratamento desatualizado");
    assertThrows(RuntimeException.class, () -> {
      entityManager.merge(staleProfile);
      entityManager.flush();
    });
  }

  @Test
  void staleProfileUpdateCannotUndoDischarge() {
    Doctor doctor = createDoctor("dra.versiondischarge@teste.br");
    Patient created = createPatient(doctor, "versiondischarge.patient@teste.br");
    UUID patientId = created.getId();
    entityManager.flush();
    entityManager.clear();

    Patient staleProfile = patientRepository.findById(patientId).orElseThrow();
    entityManager.clear();

    Patient discharge = patientRepository.findById(patientId).orElseThrow();
    discharge.setDischargedAt(Instant.now());
    discharge.setDischargedByDoctor(doctor);
    patientRepository.saveAndFlush(discharge);
    assertEquals(1, discharge.getVersion());
    entityManager.clear();

    staleProfile.setDiagnosticoValidado("Diagnóstico desatualizado");
    RuntimeException failure = assertThrows(RuntimeException.class, () -> {
      entityManager.merge(staleProfile);
      entityManager.flush();
    });
    assertNotNull(failure);
    // The failure must be an optimistic-lock conflict (mapped to 409 by
    // GlobalExceptionHandler), in either JPA or Spring wrapping.
    boolean optimistic = false;
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof OptimisticLockException
          || cause instanceof ObjectOptimisticLockingFailureException) {
        optimistic = true;
      }
    }
    assertEquals(true, optimistic);
  }

  private Doctor createDoctor(String email) {
    User user = new User();
    user.setEmail(email);
    user.setSenhaHash("hash");
    user.setPapel(PapelUsuario.MEDICO);
    user.setAtivo(true);
    userRepository.save(user);
    Doctor doctor = new Doctor();
    doctor.setUser(user);
    doctor.setNome("Dra. Teste");
    doctor.setCrm("123456");
    doctor.setCrmUf("BA");
    return doctorRepository.save(doctor);
  }

  private Patient createPatient(Doctor doctor, String email) {
    return patientRepository.save(patient(doctor, email));
  }

  private Patient patient(Doctor doctor, String email) {
    User user = new User();
    user.setEmail(email);
    user.setSenhaHash("hash");
    user.setPapel(PapelUsuario.PACIENTE);
    user.setAtivo(true);
    userRepository.save(user);
    Patient patient = new Patient();
    patient.setUser(user);
    patient.setDoctor(doctor);
    patient.setNome("Maria Silva");
    patient.setDataNascimento(LocalDate.of(1978, 4, 12));
    patient.setSexo(SexoPaciente.FEMININO);
    patient.setTelefone("(71) 99999-0000");
    patient.setCidade("Salvador");
    return patient;
  }

  private InviteToken createPendingInvite(Doctor doctor, String tokenHash) {
    InviteToken invite = new InviteToken();
    invite.setDoctor(doctor);
    invite.setTokenHash(tokenHash);
    invite.setStatus(InviteStatus.PENDENTE);
    invite.setExpiraEm(Instant.now().plusSeconds(30L * 24 * 3600));
    return inviteTokenRepository.saveAndFlush(invite);
  }
}
