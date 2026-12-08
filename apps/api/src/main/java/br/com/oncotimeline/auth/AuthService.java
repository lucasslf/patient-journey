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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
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

  // Current-password guessing guard for password change. In-memory per API
  // instance (pilot runs one task); a shared limiter is a pre-scale item.
  static final int MAX_PASSWORD_CHANGE_FAILURES = 5;
  static final Duration PASSWORD_CHANGE_WINDOW = Duration.ofMinutes(15);

  private final UserRepository userRepository;
  private final DoctorRepository doctorRepository;
  private final PatientRepository patientRepository;
  private final RefreshTokenRepository refreshTokenRepository;
  private final PasswordEncoder passwordEncoder;
  private final JwtService jwtService;
  private final AuditService auditService;
  private final long refreshValidityDays;
  private final Map<UUID, Deque<Instant>> passwordChangeFailures = new ConcurrentHashMap<>();

  public AuthService(UserRepository userRepository, DoctorRepository doctorRepository,
      PatientRepository patientRepository, RefreshTokenRepository refreshTokenRepository,
      PasswordEncoder passwordEncoder, JwtService jwtService, AuditService auditService,
      @Value("${app.jwt.refresh-token-validity-days:30}") long refreshValidityDays) {
    this.userRepository = userRepository;
    this.doctorRepository = doctorRepository;
    this.patientRepository = patientRepository;
    this.refreshTokenRepository = refreshTokenRepository;
    this.passwordEncoder = passwordEncoder;
    this.jwtService = jwtService;
    this.auditService = auditService;
    this.refreshValidityDays = refreshValidityDays;
  }

  @Transactional
  public IssuedSession login(AuthDtos.LoginRequest request) {
    User user = userRepository.findByEmailIgnoreCase(request.email()).orElse(null);
    if (user == null || !user.isAtivo()
        || !passwordEncoder.matches(request.senha(), user.getSenhaHash())) {
      auditService.registrar(null, null, "falha_login", "sessao", null, null,
          Map.of("email", request.email()), AuditResultado.NEGADO);
      throw new ApiException(HttpStatus.UNAUTHORIZED, "credenciais_invalidas",
          "E-mail ou senha inválidos.");
    }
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
    RefreshToken stored = refreshTokenRepository
        .findByTokenHash(CryptoUtils.sha256Hex(refreshToken))
        .orElseThrow(AuthService::sessaoInvalida);
    if (stored.getUser().getPapel() != expectedRole) {
      revoke(stored);
      throw sessaoInvalida();
    }
    if (stored.getRevogadoEm() != null || stored.getExpiraEm().isBefore(Instant.now())
        || !stored.getUser().isAtivo()) {
      throw sessaoInvalida();
    }
    revoke(stored);
    return issueTokens(stored.getUser());
  }

  /** Idempotent: unknown/missing cookie still succeeds (cookie is cleared). */
  @Transactional
  public void logout(String refreshToken) {
    if (refreshToken == null || refreshToken.isBlank()) {
      return;
    }
    refreshTokenRepository.findByTokenHash(CryptoUtils.sha256Hex(refreshToken))
        .ifPresent(stored -> {
          if (stored.getRevogadoEm() == null) {
            revoke(stored);
            auditService.registrar(atorTipoDe(stored.getUser()), stored.getUser().getId(),
                "logout", "sessao", null, null);
          }
        });
  }

  /**
   * Authenticated password change. Revokes every refresh session for the
   * user, then issues a fresh session for the current browser only, so other
   * devices/tabs must log in with the new password. Already-issued access
   * tokens on other devices live at most their short JWT lifetime.
   */
  @Transactional
  public IssuedSession changePassword(UUID userId, AuthDtos.ChangePasswordRequest request) {
    User user = userRepository.findById(userId)
        .filter(User::isAtivo)
        .orElseThrow(ApiException::naoAutenticado);
    if (!request.novaSenha().equals(request.confirmacaoNovaSenha())) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "senha_confirmacao_diverge",
          "A confirmação não confere com a nova senha.");
    }
    if (request.novaSenha().equals(request.senhaAtual())) {
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "senha_igual_atual",
          "A nova senha deve ser diferente da senha atual.");
    }
    requirePasswordChangeBudget(user);
    if (!passwordEncoder.matches(request.senhaAtual(), user.getSenhaHash())) {
      recordPasswordChangeFailure(user.getId());
      auditService.registrar(atorTipoDe(user), user.getId(), "falha_alteracao_senha",
          "sessao", null, null, Map.of(), AuditResultado.NEGADO);
      // 422 (not 401) so web clients do not treat this as an expired access
      // token and silently rotate+retry the password change.
      throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "senha_atual_invalida",
          "Senha atual inválida.");
    }
    passwordChangeFailures.remove(user.getId());
    user.setSenhaHash(passwordEncoder.encode(request.novaSenha()));
    userRepository.save(user);
    refreshTokenRepository.revokeAllForUser(user.getId(), Instant.now());
    IssuedSession session = issueTokens(user);
    auditService.registrar(atorTipoDe(user), user.getId(), "senha_alterada", "sessao",
        null, null);
    return session;
  }

  private void requirePasswordChangeBudget(User user) {
    Deque<Instant> failures = passwordChangeFailures.get(user.getId());
    if (failures == null) {
      return;
    }
    Instant cutoff = Instant.now().minus(PASSWORD_CHANGE_WINDOW);
    synchronized (failures) {
      while (!failures.isEmpty() && failures.peekFirst().isBefore(cutoff)) {
        failures.pollFirst();
      }
      if (failures.size() >= MAX_PASSWORD_CHANGE_FAILURES) {
        auditService.registrar(atorTipoDe(user), user.getId(), "falha_alteracao_senha",
            "sessao", null, null, Map.of("motivo", "limite_tentativas"),
            AuditResultado.NEGADO);
        throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "muitas_tentativas",
            "Muitas tentativas. Aguarde alguns minutos e tente novamente.");
      }
    }
  }

  private void recordPasswordChangeFailure(UUID userId) {
    Deque<Instant> failures =
        passwordChangeFailures.computeIfAbsent(userId, id -> new ArrayDeque<>());
    synchronized (failures) {
      failures.addLast(Instant.now());
    }
  }

  private void revoke(RefreshToken stored) {
    stored.setRevogadoEm(Instant.now());
    refreshTokenRepository.save(stored);
  }

  private static ApiException sessaoInvalida() {
    return new ApiException(HttpStatus.UNAUTHORIZED, "sessao_invalida",
        "Sessão inválida ou expirada. Faça login novamente.");
  }

  private IssuedSession issueTokens(User user) {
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
    refresh.setTokenHash(CryptoUtils.sha256Hex(refreshPlain));
    refresh.setExpiraEm(Instant.now().plusSeconds(refreshValidityDays * 24 * 3600));
    refreshTokenRepository.save(refresh);

    String accessToken = jwtService.generateAccessToken(user, patientId);
    Instant expiraEm = Instant.now().plusSeconds(jwtService.getAccessValidityMinutes() * 60);
    AuthDtos.TokenResponse response = new AuthDtos.TokenResponse(
        accessToken, "Bearer", expiraEm,
        new AuthDtos.TokenResponse.UsuarioResumo(user.getId(), user.getPapel(), nome,
            patientId));
    return new IssuedSession(response, refreshPlain);
  }

  private static AtorTipo atorTipoDe(User user) {
    return user.getPapel() == PapelUsuario.MEDICO ? AtorTipo.MEDICO : AtorTipo.PACIENTE;
  }
}
