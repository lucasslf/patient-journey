package br.com.oncotimeline.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.common.CryptoUtils;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.PapelUsuario;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.RefreshToken;
import br.com.oncotimeline.domain.RefreshTokenRepository;
import br.com.oncotimeline.domain.User;
import br.com.oncotimeline.domain.UserRepository;
import br.com.oncotimeline.security.JwtService;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

  @Mock private UserRepository userRepository;
  @Mock private DoctorRepository doctorRepository;
  @Mock private PatientRepository patientRepository;
  @Mock private RefreshTokenRepository refreshTokenRepository;
  @Mock private PasswordEncoder passwordEncoder;
  @Mock private JwtService jwtService;
  @Mock private AuditService auditService;

  private AuthService service;
  private User patientUser;
  private User doctorUser;

  @BeforeEach
  void setup() {
    service = new AuthService(userRepository, doctorRepository, patientRepository,
        refreshTokenRepository, passwordEncoder, jwtService, auditService, 30);
    patientUser = user(PapelUsuario.PACIENTE);
    doctorUser = user(PapelUsuario.MEDICO);
    Patient patient = new Patient();
    patient.setId(UUID.randomUUID());
    patient.setUser(patientUser);
    patient.setNome("Maria");
    lenient().when(patientRepository.findByUserId(patientUser.getId()))
        .thenReturn(Optional.of(patient));
    Doctor doctor = new Doctor();
    doctor.setId(UUID.randomUUID());
    doctor.setUser(doctorUser);
    doctor.setNome("Dra. Exemplo");
    lenient().when(doctorRepository.findByUserId(doctorUser.getId()))
        .thenReturn(Optional.of(doctor));
    lenient().when(jwtService.generateAccessToken(any(), any())).thenReturn("access-token");
    lenient().when(jwtService.getAccessValidityMinutes()).thenReturn(15L);
  }

  private static User user(PapelUsuario papel) {
    User user = new User();
    user.setId(UUID.randomUUID());
    user.setEmail(papel == PapelUsuario.MEDICO ? "dra@example.com" : "maria@example.com");
    user.setSenhaHash("hash-atual");
    user.setPapel(papel);
    user.setAtivo(true);
    return user;
  }

  private RefreshToken stored(User user, String plain) {
    RefreshToken token = new RefreshToken();
    token.setId(UUID.randomUUID());
    token.setUser(user);
    token.setTokenHash(CryptoUtils.sha256Hex(plain));
    token.setExpiraEm(Instant.now().plusSeconds(3600));
    when(refreshTokenRepository.findByTokenHash(CryptoUtils.sha256Hex(plain)))
        .thenReturn(Optional.of(token));
    return token;
  }

  @Test
  void refreshRotatesAndRevokesThePresentedToken() {
    RefreshToken old = stored(patientUser, "old-refresh");
    AuthService.IssuedSession session = service.refresh("old-refresh", PapelUsuario.PACIENTE);
    assertNotNull(old.getRevogadoEm());
    assertNotEquals("old-refresh", session.refreshPlain());
    assertEquals("access-token", session.response().accessToken());
    assertEquals(PapelUsuario.PACIENTE, session.response().usuario().papel());
  }

  @Test
  void reusedRevokedRefreshIsRejected() {
    RefreshToken old = stored(patientUser, "old-refresh");
    old.setRevogadoEm(Instant.now());
    ApiException error = assertThrows(ApiException.class,
        () -> service.refresh("old-refresh", PapelUsuario.PACIENTE));
    assertEquals(401, error.getStatus().value());
  }

  @Test
  void missingCookieTokenIsRejected() {
    assertThrows(ApiException.class, () -> service.refresh(null, PapelUsuario.PACIENTE));
    assertThrows(ApiException.class, () -> service.refresh("token", null));
  }

  @Test
  void roleMismatchRefreshRevokesTokenAndIsRejected() {
    RefreshToken doctorToken = stored(doctorUser, "doctor-refresh");
    assertThrows(ApiException.class,
        () -> service.refresh("doctor-refresh", PapelUsuario.PACIENTE));
    assertNotNull(doctorToken.getRevogadoEm());
  }

  @Test
  void logoutIsIdempotentWithoutCookie() {
    service.logout(null);
    service.logout("");
  }

  @Test
  void changePasswordRevokesAllSessionsAndIssuesFreshOne() {
    when(userRepository.findById(patientUser.getId())).thenReturn(Optional.of(patientUser));
    when(passwordEncoder.matches("senha-atual-123", "hash-atual")).thenReturn(true);
    when(passwordEncoder.encode("nova-senha-forte-456")).thenReturn("hash-novo");
    AuthService.IssuedSession session = service.changePassword(patientUser.getId(),
        new AuthDtos.ChangePasswordRequest(
            "senha-atual-123", "nova-senha-forte-456", "nova-senha-forte-456"));
    assertEquals("hash-novo", patientUser.getSenhaHash());
    assertNotNull(session.refreshPlain());
    verify(refreshTokenRepository).revokeAllForUser(eq(patientUser.getId()), any());
    verify(auditService).registrar(any(), eq(patientUser.getId()), eq("senha_alterada"),
        eq("sessao"), eq(null), eq(null));
  }

  @Test
  void changePasswordRejectsWrongCurrentAndMismatchedConfirmation() {
    when(userRepository.findById(patientUser.getId())).thenReturn(Optional.of(patientUser));
    when(passwordEncoder.matches("errada-123456", "hash-atual")).thenReturn(false);
    ApiException wrong = assertThrows(ApiException.class, () -> service.changePassword(
        patientUser.getId(),
        new AuthDtos.ChangePasswordRequest(
            "errada-123456", "nova-senha-forte-456", "nova-senha-forte-456")));
    assertEquals(422, wrong.getStatus().value());
    assertEquals("senha_atual_invalida", wrong.getCodigo());

    ApiException mismatch = assertThrows(ApiException.class, () -> service.changePassword(
        patientUser.getId(),
        new AuthDtos.ChangePasswordRequest(
            "senha-atual-123", "nova-senha-forte-456", "outra-senha-forte-789")));
    assertEquals("senha_confirmacao_diverge", mismatch.getCodigo());
  }

  @Test
  void repeatedWrongCurrentPasswordHitsAttemptLimit() {
    when(userRepository.findById(patientUser.getId())).thenReturn(Optional.of(patientUser));
    when(passwordEncoder.matches(any(), eq("hash-atual"))).thenReturn(false);
    for (int i = 0; i < AuthService.MAX_PASSWORD_CHANGE_FAILURES; i++) {
      assertThrows(ApiException.class, () -> service.changePassword(patientUser.getId(),
          new AuthDtos.ChangePasswordRequest(
              "errada-123456", "nova-senha-forte-456", "nova-senha-forte-456")));
    }
    ApiException limited = assertThrows(ApiException.class, () -> service.changePassword(
        patientUser.getId(),
        new AuthDtos.ChangePasswordRequest(
            "errada-123456", "nova-senha-forte-456", "nova-senha-forte-456")));
    assertEquals(429, limited.getStatus().value());
  }
}
