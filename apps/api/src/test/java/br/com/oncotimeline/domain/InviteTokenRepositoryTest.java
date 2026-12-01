package br.com.oncotimeline.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import br.com.oncotimeline.common.CryptoUtils;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

/**
 * Teste de repositório contra PostgreSQL real (serviço do CI). Prova o
 * mapeamento JPA <-> ENUMs do Postgres e o trigger do limite de 5 vagas.
 * O schema vem do Flyway (V1__init.sql), aplicado automaticamente no
 * DataSource de teste.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = Replace.NONE)
@ActiveProfiles("test")
class InviteTokenRepositoryTest {

  @Autowired
  private UserRepository userRepository;
  @Autowired
  private DoctorRepository doctorRepository;
  @Autowired
  private PatientRepository patientRepository;
  @Autowired
  private InviteTokenRepository inviteTokenRepository;

  @Test
  void contaConvitesPendentesNaoExpirados() {
    Doctor doctor = criarMedico("dra@teste.br");
    novoConvite(doctor, "hash-1");
    novoConvite(doctor, "hash-2");

    long pendentes = inviteTokenRepository.countByDoctorIdAndStatusAndExpiraEmAfter(
        doctor.getId(), InviteStatus.PENDENTE, Instant.now());

    assertEquals(2L, pendentes);
  }

  @Test
  void triggerBarraSextaVagaNoBanco() {
    Doctor doctor = criarMedico("dra2@teste.br");
    criarPaciente(doctor, "paciente@teste.br");
    novoConvite(doctor, "hash-1");
    novoConvite(doctor, "hash-2");
    novoConvite(doctor, "hash-3");
    novoConvite(doctor, "hash-4");

    // 1 paciente + 4 convites = 5 vagas. O 5º convite deve ser barrado.
    assertThrows(DataIntegrityViolationException.class, () -> {
      InviteToken quinto = novoConviteSemSalvar(doctor, "hash-5");
      inviteTokenRepository.saveAndFlush(quinto);
    });
  }

  private Doctor criarMedico(String email) {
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

  private Patient criarPaciente(Doctor doctor, String email) {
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
    return patientRepository.save(patient);
  }

  private void novoConvite(Doctor doctor, String hash) {
    inviteTokenRepository.saveAndFlush(novoConviteSemSalvar(doctor, hash));
  }

  private InviteToken novoConviteSemSalvar(Doctor doctor, String hash) {
    InviteToken invite = new InviteToken();
    invite.setDoctor(doctor);
    invite.setTokenHash(CryptoUtils.sha256Hex(hash));
    invite.setStatus(InviteStatus.PENDENTE);
    invite.setExpiraEm(Instant.now().plusSeconds(30L * 24 * 3600));
    return invite;
  }
}
