package br.com.oncotimeline.auth;

import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.common.CryptoUtils;
import br.com.oncotimeline.domain.AtorTipo;
import br.com.oncotimeline.domain.AuditResultado;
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
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Authentication: login, refresh (rotating) and logout. The access token is
 * a short JWT kept in browser memory; the refresh token is opaque, stored
 * hashed, and only ever sent to the browser in an HttpOnly cookie.
 */
@Service
public class AuthService {

  /** Issued session: JSON body plus the refresh plaintext for the cookie. */
  public record IssuedSession(AuthDtos.TokenResponse response, String refreshPlain) {
  }

  // Valid BCrypt hash used only to spend comparable time when the account
  // does not exist / is inactive, keeping login errors generic.
  private static final String DUMMY_PASSWORD_HASH =
      "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";

  private final UserRepository userRepository;
  private final DoctorRepository doctorRepository;
  private final PatientRepository patientRepository;
  private final RefreshTokenRepository refreshTokenRepository;
  private final PasswordEncoder passwordEncoder;
  private final JwtService jwtService;
  private final AuditService auditService;
  private final long refreshValidityDays;
  private final AuthAttemptLimiter attemptLimiter;

  @PersistenceContext
  private EntityManager entityManager;

  public AuthService(UserRepository userRepository, DoctorRepository doctorRepository,
      PatientRepository patientRepository, RefreshTokenRepository refreshTokenRepository,
      PasswordEncoder passwordEncoder, JwtService jwtService, AuditService auditService,
      AuthAttemptLimiter attemptLimiter,
      @Value("${app.jwt.refresh-token-validity-days:30}") long refreshValidityDays) {
    this.userRepository = userRepository;
    this.doctorRepository = doctorRepository;
    this.patientRepository = patientRepository;
    this.refreshTokenRepository = refreshTokenRepository;
    this.passwordEncoder = passwordEncoder;
    this.jwtService = jwtService;
    this.auditService = auditService;
    this.attemptLimiter = attemptLimiter;
    this.refreshValidityDays = refreshValidityDays;
  }

  @Transactional
  public IssuedSession login(AuthDtos.LoginRequest request, String clientAddress) {
    List<AuthAttemptLimiter.Bucket> buckets = List.of(
        AuthAttemptLimiter.loginIdentifier(request.email()),
        AuthAttemptLimiter.loginIp(clientAddress));
    // M10: reserve the attempt atomically before verifying the password;
    // a concurrent burst can no longer pass the budget check en masse.
    AuthAttemptLimiter.Reservation reservation = attemptLimiter.reserve(buckets);
    User user = userRepository.findByEmailIgnoreCase(request.email()).orElse(null);
    if (user != null) {
      // Session lock (M11): issuance serializes with password change /
      // deletion, and the password check uses the current hash.
      user = userRepository.findByIdForUpdate(user.getId()).orElse(user);
      entityManager.refresh(user);
    }
    boolean passwordOk = passwordEncoder.matches(request.senha(),
        user == null ? DUMMY_PASSWORD_HASH : user.getSenhaHash());
    if (user == null || !user.isAtivo() || !passwordOk) {
      // Reservation rows stay: they are the recorded failure.
      // No e-mail/IP/password in audit metadata.
      auditService.registrarInNewTransaction(null, null, "falha_login", "sessao", null, null,
          Map.of(), AuditResultado.NEGADO);
      throw new ApiException(HttpStatus.UNAUTHORIZED, "credenciais_invalidas",
          "E-mail ou senha inválidos.");
    }
    attemptLimiter.release(reservation);
    attemptLimiter.reset(List.of(AuthAttemptLimiter.loginIdentifier(request.email())));
    user.setUltimoLoginEm(Instant.now());
    userRepository.save(user);
    IssuedSession session = issueTokens(user);
    auditService.registrar(atorTipoDe(user), user.getId(), "login", "sessao", null, null);
    return session;
  }

  /**
   * Rotates the refresh token from the role cookie. A token whose user role
   * does not match the selected app is revoked and rejected, so a leftover
   * cookie can never mint a session for the wrong app.
   */
  @Transactional
  public IssuedSession refresh(String refreshToken, PapelUsuario expectedRole) {
    if (refreshToken == null || refreshToken.isBlank() || expectedRole == null) {
      throw sessaoInvalida();
    }
    String tokenHash = CryptoUtils.sha256Hex(refreshToken);
    RefreshToken located = refreshTokenRepository.findByTokenHash(tokenHash)
        .orElseThrow(AuthService::sessaoInvalida);
    UUID userId = located.getUser().getId();
    UUID familyId = located.getFamilyId();
    // Session lock first (M11): logout, password change, and deletion take
    // the same user-row lock before revoking, so the successor minted here
    // can never survive a concurrent revocation.
    User user = userRepository.findByIdForUpdate(userId)
        .orElseThrow(AuthService::sessaoInvalida);
    entityManager.refresh(user);
    // Atomic claim: exactly one concurrent refresh rotates this token.
    int claimed = refreshTokenRepository.claimByTokenHash(tokenHash, Instant.now());
    if (claimed == 0) {
      // Already revoked: replay of a rotated/logged-out token. Revoke the
      // whole family, including any live successor (reuse detection).
      refreshTokenRepository.revokeFamily(familyId, Instant.now());
      throw sessaoInvalida();
    }
    RefreshToken stored = refreshTokenRepository.findByTokenHash(tokenHash)
        .orElseThrow(AuthService::sessaoInvalida);
    if (user.getPapel() != expectedRole
        || stored.getExpiraEm().isBefore(Instant.now())
        || !user.isAtivo()) {
      refreshTokenRepository.revokeFamily(familyId, Instant.now());
      throw sessaoInvalida();
    }
    return issueTokens(user, familyId);
  }

  /** Idempotent: unknown/missing cookie still succeeds (cookie is cleared). */
  @Transactional
  public void logout(String refreshToken) {
    if (refreshToken == null || refreshToken.isBlank()) {
      return;
    }
    String tokenHash = CryptoUtils.sha256Hex(refreshToken);
    refreshTokenRepository.findByTokenHash(tokenHash).ifPresent(located -> {
      UUID userId = located.getUser().getId();
      UUID familyId = located.getFamilyId();
      // Same session lock as refresh (M11): a racing rotation either
      // commits first (then this logout sees the old token revoked and
      // kills the family/successor as reuse) or waits and then fails.
      User user = userRepository.findByIdForUpdate(userId).orElse(null);
      if (user == null) {
        return;
      }
      int claimed = refreshTokenRepository.claimByTokenHash(tokenHash, Instant.now());
      if (claimed == 0) {
        refreshTokenRepository.revokeFamily(familyId, Instant.now());
      }
      auditService.registrar(atorTipoDe(user), user.getId(),
          "logout", "sessao", null, null);
    });
  }

  /**
   * Authenticated password change. Revokes every refresh session for the
   * user, then issues a fresh session for the current browser only, so other
   * devices/tabs must log in with the new password. Already-issued access
   * tokens on other devices live at most their short JWT lifetime.
   */
  @Transactional
  public IssuedSession changePassword(
      UUID userId, AuthDtos.ChangePasswordRequest request, String clientAddress) {
    // Session lock (M11) before verifying/revoking: a racing refresh
    // either rotates first (its successor is revoked below) or waits and
    // then finds its token revoked.
    User user = userRepository.findByIdForUpdate(userId)
        .filter(User::isAtivo)
        .orElseThrow(ApiException::naoAutenticado);
    entityManager.refresh(user);
    if (!user.isAtivo()) {
      throw ApiException.naoAutenticado();
    }
    if (!request.novaSenha().equals(request.confirmacaoNovaSenha())) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "senha_confirmacao_diverge",
          "A confirmação não confere com a nova senha.");
    }
    if (request.novaSenha().equals(request.senhaAtual())) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "senha_igual_atual",
          "A nova senha deve ser diferente da senha atual.");
    }
    List<AuthAttemptLimiter.Bucket> buckets = List.of(
        AuthAttemptLimiter.passwordChangeUser(user.getId()),
        AuthAttemptLimiter.passwordChangeIp(clientAddress));
    AuthAttemptLimiter.Reservation reservation;
    try {
      reservation = attemptLimiter.reserve(buckets);
    } catch (ApiException exception) {
      if (exception.getStatus() == HttpStatus.TOO_MANY_REQUESTS) {
        auditService.registrarInNewTransaction(atorTipoDe(user), user.getId(), "falha_alteracao_senha",
            "sessao", null, null, Map.of("motivo", "limite_tentativas"),
            AuditResultado.NEGADO);
      }
      throw exception;
    }
    if (!passwordEncoder.matches(request.senhaAtual(), user.getSenhaHash())) {
      // Reservation rows stay: they are the recorded failure.
      auditService.registrarInNewTransaction(atorTipoDe(user), user.getId(), "falha_alteracao_senha",
          "sessao", null, null, Map.of(), AuditResultado.NEGADO);
      // 422 (not 401) so web clients do not treat this as an expired access
      // token and silently rotate+retry the password change.
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "senha_atual_invalida",
          "Senha atual inválida.");
    }
    attemptLimiter.release(reservation);
    attemptLimiter.reset(List.of(AuthAttemptLimiter.passwordChangeUser(user.getId())));
    user.setSenhaHash(passwordEncoder.encode(request.novaSenha()));
    user.setMustChangePassword(false);
    userRepository.save(user);
    refreshTokenRepository.revokeAllForUser(user.getId(), Instant.now());
    IssuedSession session = issueTokens(user);
    auditService.registrar(atorTipoDe(user), user.getId(), "senha_alterada", "sessao",
        null, null);
    return session;
  }

  private static ApiException sessaoInvalida() {
    return new ApiException(HttpStatus.UNAUTHORIZED, "sessao_invalida",
        "Sessão inválida ou expirada. Faça login novamente.");
  }

  private IssuedSession issueTokens(User user) {
    return issueTokens(user, UUID.randomUUID());
  }

  private IssuedSession issueTokens(User user, UUID familyId) {
    UUID patientId = null;
    String nome;
    if (user.getPapel() == PapelUsuario.PACIENTE) {
      Patient patient = patientRepository.findByUserId(user.getId())
          .orElseThrow(() -> new IllegalStateException(
              "Usuário paciente sem perfil: " + user.getId()));
      patientId = patient.getId();
      nome = patient.getNome();
    } else {
      Doctor doctor = doctorRepository.findByUserId(user.getId())
          .orElseThrow(() -> new IllegalStateException(
              "Usuário médico sem perfil: " + user.getId()));
      nome = doctor.getNome();
    }

    String refreshPlain = CryptoUtils.newSecureToken();
    RefreshToken refresh = new RefreshToken();
    refresh.setUser(user);
    refresh.setFamilyId(familyId);
    refresh.setTokenHash(CryptoUtils.sha256Hex(refreshPlain));
    refresh.setExpiraEm(Instant.now().plusSeconds(refreshValidityDays * 24 * 3600));
    refreshTokenRepository.save(refresh);

    String accessToken = jwtService.generateAccessToken(user, patientId);
    Instant expiraEm = Instant.now().plusSeconds(jwtService.getAccessValidityMinutes() * 60);
    AuthDtos.TokenResponse response = new AuthDtos.TokenResponse(
        accessToken, "Bearer", expiraEm,
        new AuthDtos.TokenResponse.UsuarioResumo(user.getId(), user.getPapel(), nome,
            patientId, user.isMustChangePassword()));
    return new IssuedSession(response, refreshPlain);
  }

  private static AtorTipo atorTipoDe(User user) {
    return user.getPapel() == PapelUsuario.MEDICO ? AtorTipo.MEDICO : AtorTipo.PACIENTE;
  }
}
