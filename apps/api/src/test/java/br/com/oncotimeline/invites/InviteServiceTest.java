package br.com.oncotimeline.invites;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.InviteStatus;
import br.com.oncotimeline.domain.InviteToken;
import br.com.oncotimeline.domain.InviteTokenRepository;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.User;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class InviteServiceTest {

  @Mock
  private DoctorRepository doctorRepository;
  @Mock
  private PatientRepository patientRepository;
  @Mock
  private InviteTokenRepository inviteTokenRepository;
  @Mock
  private AuditService auditService;

  private InviteService inviteService;

  @BeforeEach
  void setup() {
    inviteService = new InviteService(doctorRepository, patientRepository,
        inviteTokenRepository, auditService, 30, 5, "https://app.patient-journey.local");
  }

  @Test
  void criarConviteComVagasLivresDevolveLinkUmaVez() {
    Doctor doctor = doctor();
    when(doctorRepository.findByUserId(doctor.getUser().getId()))
        .thenReturn(Optional.of(doctor));
    when(doctorRepository.findByIdForUpdate(doctor.getId()))
        .thenReturn(Optional.of(doctor));
    when(patientRepository.countByDoctorIdAndDischargedAtIsNull(doctor.getId())).thenReturn(2L);
    when(inviteTokenRepository.countByDoctorIdAndStatusAndExpiraEmAfter(any(), any(), any()))
        .thenReturn(1L);
    // O save real (Hibernate) preenche o id na própria entidade; o mock
    // precisa emular isso, senão InviteService.criarConvite dá NPE ao
    // auditar com invite.getId().
    when(inviteTokenRepository.save(any(InviteToken.class))).thenAnswer(invocation -> {
      InviteToken token = invocation.getArgument(0);
      token.setId(UUID.randomUUID());
      return token;
    });

    InviteDtos.ConviteCriado criado =
        inviteService.criarConvite(doctor.getUser().getId());

    assertEquals(InviteStatus.PENDENTE, criado.status());
    assertTrue(criado.link().startsWith("https://app.patient-journey.local/pt-BR/cadastro.html?token="));
    assertTrue(criado.link().length() > 60); // link + token opaco
    verify(inviteTokenRepository).save(any(InviteToken.class));
  }

  @Test
  void criarConviteCom5VagasOcupadasRetorna409() {
    Doctor doctor = doctor();
    when(doctorRepository.findByUserId(doctor.getUser().getId()))
        .thenReturn(Optional.of(doctor));
    when(doctorRepository.findByIdForUpdate(doctor.getId()))
        .thenReturn(Optional.of(doctor));
    when(patientRepository.countByDoctorIdAndDischargedAtIsNull(doctor.getId())).thenReturn(3L);
    when(inviteTokenRepository.countByDoctorIdAndStatusAndExpiraEmAfter(any(), any(), any()))
        .thenReturn(2L);

    ApiException erro = assertThrows(ApiException.class,
        () -> inviteService.criarConvite(doctor.getUser().getId()));

    assertEquals("limite_vagas", erro.getCodigo());
    assertEquals(409, erro.getStatus().value());
    verify(inviteTokenRepository, never()).save(any());
  }

  @Test
  void detalharConviteDeOutroMedicoRetorna403() {
    Doctor doctor = doctor();
    UUID outroDoctorId = UUID.randomUUID();
    InviteToken invite = new InviteToken();
    invite.setId(UUID.randomUUID());
    Doctor outro = new Doctor();
    outro.setId(outroDoctorId);
    invite.setDoctor(outro);
    invite.setStatus(InviteStatus.PENDENTE);
    invite.setExpiraEm(Instant.now().plusSeconds(3600));

    when(doctorRepository.findByUserId(doctor.getUser().getId()))
        .thenReturn(Optional.of(doctor));
    when(inviteTokenRepository.findById(invite.getId()))
        .thenReturn(Optional.of(invite));

    ApiException erro = assertThrows(ApiException.class,
        () -> inviteService.detalharConvite(doctor.getUser().getId(), invite.getId()));

    assertEquals("acesso_negado", erro.getCodigo());
    assertEquals(403, erro.getStatus().value());
  }

  @Test
  void revogarConviteNaoPendenteRetorna409() {
    Doctor doctor = doctor();
    InviteToken invite = new InviteToken();
    invite.setId(UUID.randomUUID());
    invite.setDoctor(doctor);
    invite.setStatus(InviteStatus.ACEITO);

    when(doctorRepository.findByUserId(doctor.getUser().getId()))
        .thenReturn(Optional.of(doctor));
    when(doctorRepository.findByIdForUpdate(doctor.getId()))
        .thenReturn(Optional.of(doctor));
    when(inviteTokenRepository.findByIdForUpdate(invite.getId()))
        .thenReturn(Optional.of(invite));

    ApiException erro = assertThrows(ApiException.class,
        () -> inviteService.revogarConvite(doctor.getUser().getId(), invite.getId()));

    assertEquals("convite_nao_pendente", erro.getCodigo());
    assertEquals(409, erro.getStatus().value());
  }

  @Test
  void reemitirConviteNaQuintaVagaRevogaAntesDeCriarNovo() {
    Doctor doctor = doctor();
    InviteToken antigo = pendingInvite(doctor);
    when(doctorRepository.findByUserId(doctor.getUser().getId()))
        .thenReturn(Optional.of(doctor));
    when(doctorRepository.findByIdForUpdate(doctor.getId()))
        .thenReturn(Optional.of(doctor));
    when(inviteTokenRepository.findByIdForUpdate(antigo.getId())).thenReturn(Optional.of(antigo));
    // 4 patients + the pending invite being replaced = all 5 slots.
    when(patientRepository.countByDoctorIdAndDischargedAtIsNull(doctor.getId())).thenReturn(4L);
    when(inviteTokenRepository.countByDoctorIdAndStatusAndExpiraEmAfter(any(), any(), any()))
        .thenReturn(1L);
    when(inviteTokenRepository.saveAndFlush(any(InviteToken.class))).thenAnswer(invocation -> {
      InviteToken token = invocation.getArgument(0);
      if (token.getId() == null) {
        token.setId(UUID.randomUUID());
      }
      return token;
    });

    InviteDtos.ConviteCriado criado =
        inviteService.reemitirConvite(doctor.getUser().getId(), antigo.getId());

    assertEquals(InviteStatus.REVOGADO, antigo.getStatus());
    assertEquals(InviteStatus.PENDENTE, criado.status());
    var order = inOrder(inviteTokenRepository);
    order.verify(inviteTokenRepository).saveAndFlush(antigo);
    order.verify(inviteTokenRepository).saveAndFlush(
        org.mockito.ArgumentMatchers.argThat(
            token -> token != antigo && token.getStatus() == InviteStatus.PENDENTE));
  }

  @Test
  void reemitirConviteSemVagaAlemDoAntigoRetorna409SemRevogar() {
    Doctor doctor = doctor();
    InviteToken antigo = pendingInvite(doctor);
    when(doctorRepository.findByUserId(doctor.getUser().getId()))
        .thenReturn(Optional.of(doctor));
    when(doctorRepository.findByIdForUpdate(doctor.getId()))
        .thenReturn(Optional.of(doctor));
    when(inviteTokenRepository.findByIdForUpdate(antigo.getId())).thenReturn(Optional.of(antigo));
    // Legacy over-capacity state: 5 patients plus this pending invite.
    when(patientRepository.countByDoctorIdAndDischargedAtIsNull(doctor.getId())).thenReturn(5L);
    when(inviteTokenRepository.countByDoctorIdAndStatusAndExpiraEmAfter(any(), any(), any()))
        .thenReturn(1L);

    ApiException erro = assertThrows(ApiException.class,
        () -> inviteService.reemitirConvite(doctor.getUser().getId(), antigo.getId()));

    assertEquals("limite_vagas", erro.getCodigo());
    assertEquals(409, erro.getStatus().value());
    assertEquals(InviteStatus.PENDENTE, antigo.getStatus());
    verify(inviteTokenRepository, never()).saveAndFlush(any());
  }

  private static InviteToken pendingInvite(Doctor doctor) {
    InviteToken invite = new InviteToken();
    invite.setId(UUID.randomUUID());
    invite.setDoctor(doctor);
    invite.setStatus(InviteStatus.PENDENTE);
    invite.setExpiraEm(Instant.now().plusSeconds(3600));
    return invite;
  }

  private static Doctor doctor() {
    User user = new User();
    user.setId(UUID.randomUUID());
    Doctor doctor = new Doctor();
    doctor.setId(UUID.randomUUID());
    doctor.setUser(user);
    doctor.setNome("Dra. Teste");
    return doctor;
  }
}
