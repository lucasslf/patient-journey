package br.com.oncotimeline.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
import jakarta.persistence.EntityManager;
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
  @Mock private AuthAttemptLimiter attemptLimiter;

  private AuthService service;
  private User patientUser;
  private User doctorUser;

  @BeforeEach
  void setup() {
    service = new AuthService(userRepository, doctorRepository, patientRepository,
        refreshTokenRepository, passwordEncoder, jwtService, auditService,
        attemptLimiter, 30);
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
    org.springframework.test.util.ReflectionTestUtils.setField(
        service, "entityManager", org.mockito.Mockito.mock(EntityManager.class));
    lenient().when(userRepository.findByIdForUpdate(patientUser.getId()))
        .thenReturn(Optional.of(patientUser));
    lenient().when(userRepository.findByIdForUpdate(doctorUser.getId()))
        .thenReturn(Optional.of(doctorUser));
    lenient().when(attemptLimiter.reserve(any()))
        .thenReturn(new AuthAttemptLimiter.Reservation(java.util.List.of()));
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
    token.setFamilyId(UUID.randomUUID());
    token.setTokenHash(CryptoUtils.sha256Hex(plain));
    token.setExpiraEm(Instant.now().plusSeconds(3600));
    when(refreshTokenRepository.findByTokenHash(CryptoUtils.sha256Hex(plain)))
        .thenReturn(Optional.of(token));
    return token;
  }

  @Test
  void refreshRotatesAndRevokesThePresentedToken() {
    RefreshToken old = stored(patientUser, "old-refresh");
    when(refreshTokenRepository.claimByTokenHash(
        eq(CryptoUtils.sha256Hex("old-refresh")), any())).thenReturn(1);
    AuthService.IssuedSession session = service.refresh("old-refresh", PapelUsuario.PACIENTE);
    verify(refreshTokenRepository).claimByTokenHash(
        eq(CryptoUtils.sha256Hex("old-refresh")), any());
    assertNotEquals("old-refresh", session.refreshPlain());
    assertEquals("access-token", session.response().accessToken());
    assertEquals(PapelUsuario.PACIENTE, session.response().usuario().papel());
  }

  @Test
  void reusedRevokedRefreshIsRejectedAndRevokesFamily() {
    RefreshToken old = stored(patientUser, "old-refresh");
    old.setRevogadoEm(Instant.now());
    // Atomic claim loses: token already revoked (rotated/logged out).
    when(refreshTokenRepository.claimByTokenHash(
        eq(CryptoUtils.sha256Hex("old-refresh")), any())).thenReturn(0);
    ApiException error = assertThrows(ApiException.class,
        () -> service.refresh("old-refresh", PapelUsuario.PACIENTE));
    assertEquals(401, error.getStatus().value());
    // M11 reuse detection kills the successor in the same family.
    verify(refreshTokenRepository).revokeFamily(eq(old.getFamilyId()), any());
  }

  @Test
  void logoutWithRotatedTokenRevokesFamily() {
    RefreshToken old = stored(patientUser, "old-refresh");
    when(refreshTokenRepository.claimByTokenHash(
        eq(CryptoUtils.sha256Hex("old-refresh")), any())).thenReturn(0);
    service.logout("old-refresh");
    verify(refreshTokenRepository).revokeFamily(eq(old.getFamilyId()), any());
  }

  @Test
  void missingCookieTokenIsRejected() {
    assertThrows(ApiException.class, () -> service.refresh(null, PapelUsuario.PACIENTE));
    assertThrows(ApiException.class, () -> service.refresh("token", null));
  }

  @Test
  void roleMismatchRefreshRevokesTokenAndIsRejected() {
    RefreshToken doctorToken = stored(doctorUser, "doctor-refresh");
    when(refreshTokenRepository.claimByTokenHash(
        eq(CryptoUtils.sha256Hex("doctor-refresh")), any())).thenReturn(1);
    assertThrows(ApiException.class,
        () -> service.refresh("doctor-refresh", PapelUsuario.PACIENTE));
    verify(refreshTokenRepository).revokeFamily(eq(doctorToken.getFamilyId()), any());
  }

  @Test
  void logoutIsIdempotentWithoutCookie() {
    service.logout(null);
    service.logout("");
  }

  @Test
  void changePasswordRevokesAllSessionsAndIssuesFreshOne() {
    patientUser.setMustChangePassword(true);
    when(userRepository.findByIdForUpdate(patientUser.getId())).thenReturn(Optional.of(patientUser));
    when(passwordEncoder.matches("senha-atual-123", "hash-atual")).thenReturn(true);
    when(passwordEncoder.encode("nova-senha-forte-456")).thenReturn("hash-novo");
    AuthService.IssuedSession session = service.changePassword(patientUser.getId(),
        new AuthDtos.ChangePasswordRequest(
            "senha-atual-123", "nova-senha-forte-456", "nova-senha-forte-456"),
        "203.0.113.10");
    assertEquals("hash-novo", patientUser.getSenhaHash());
    assertFalse(patientUser.isMustChangePassword());
    assertFalse(session.response().usuario().mustChangePassword());
    assertNotNull(session.refreshPlain());
    verify(refreshTokenRepository).revokeAllForUser(eq(patientUser.getId()), any());
    verify(auditService).registrar(any(), eq(patientUser.getId()), eq("senha_alterada"),
        eq("sessao"), eq(null), eq(null));
  }

  @Test
  void seededDoctorLoginReportsForcedPasswordChange() {
    doctorUser.setMustChangePassword(true);
    when(userRepository.findByEmailIgnoreCase("dra@example.com"))
        .thenReturn(Optional.of(doctorUser));
    when(passwordEncoder.matches("senha-inicial-123", "hash-atual")).thenReturn(true);
    AuthService.IssuedSession session = service.login(
        new AuthDtos.LoginRequest("dra@example.com", "senha-inicial-123"),
        "203.0.113.10");
    assertTrue(session.response().usuario().mustChangePassword());
  }

  @Test
  void changePasswordRejectsWrongCurrentAndMismatchedConfirmation() {
    when(userRepository.findByIdForUpdate(patientUser.getId())).thenReturn(Optional.of(patientUser));
    when(passwordEncoder.matches("errada-123456", "hash-atual")).thenReturn(false);
    ApiException wrong = assertThrows(ApiException.class, () -> service.changePassword(
        patientUser.getId(),
        new AuthDtos.ChangePasswordRequest(
            "errada-123456", "nova-senha-forte-456", "nova-senha-forte-456"),
        "203.0.113.10"));
    assertEquals(422, wrong.getStatus().value());
    assertEquals("senha_atual_invalida", wrong.getCodigo());

    ApiException mismatch = assertThrows(ApiException.class, () -> service.changePassword(
        patientUser.getId(),
        new AuthDtos.ChangePasswordRequest(
            "senha-atual-123", "nova-senha-forte-456", "outra-senha-forte-789"),
        "203.0.113.10"));
    assertEquals("senha_confirmacao_diverge", mismatch.getCodigo());
  }

  @Test
  void loginFailureRecordsSharedLimiterAndSuccessResetsIdentifier() {
    when(userRepository.findByEmailIgnoreCase("maria@example.com"))
        .thenReturn(Optional.of(patientUser));
    when(passwordEncoder.matches("errada-123456", "hash-atual")).thenReturn(false);
    ApiException error = assertThrows(ApiException.class, () -> service.login(
        new AuthDtos.LoginRequest("maria@example.com", "errada-123456"),
        "203.0.113.10"));
    assertEquals("credenciais_invalidas", error.getCodigo());
    // M10: attempt reserved atomically up front; failure keeps the rows.
    verify(attemptLimiter).reserve(any());
    verify(attemptLimiter, org.mockito.Mockito.never()).release(any());

    when(passwordEncoder.matches("senha-atual-123", "hash-atual")).thenReturn(true);
    service.login(new AuthDtos.LoginRequest("maria@example.com", "senha-atual-123"),
        "203.0.113.10");
    verify(attemptLimiter).release(any());
    verify(attemptLimiter).reset(any());
  }

  @Test
  void unknownLoginIsGenericAndStillLimited() {
    when(userRepository.findByEmailIgnoreCase("ninguem@example.com"))
        .thenReturn(Optional.empty());
    when(passwordEncoder.matches(eq("errada-123456"), any())).thenReturn(false);
    ApiException error = assertThrows(ApiException.class, () -> service.login(
        new AuthDtos.LoginRequest("ninguem@example.com", "errada-123456"),
        "203.0.113.10"));
    assertEquals(401, error.getStatus().value());
    assertEquals("credenciais_invalidas", error.getCodigo());
    verify(attemptLimiter).reserve(any());
  }
}
