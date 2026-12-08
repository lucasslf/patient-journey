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
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Autenticação: login, refresh (com rotação) e logout. O access token é um
 * JWT curto (15 min); o refresh token é opaco e vive no banco (só o hash).
 */
@Service
public class AuthService {

  private final UserRepository userRepository;
  private final DoctorRepository doctorRepository;
  private final PatientRepository patientRepository;
  private final RefreshTokenRepository refreshTokenRepository;
  private final PasswordEncoder passwordEncoder;
  private final JwtService jwtService;
  private final AuditService auditService;
  private final long refreshValidityDays;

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
  public AuthDtos.TokenResponse login(AuthDtos.LoginRequest request) {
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
    AuthDtos.TokenResponse tokens = issueTokens(user);
    auditService.registrar(atorTipoDe(user), user.getId(), "login", "sessao", null, null);
    return tokens;
  }

  @Transactional
  public AuthDtos.TokenResponse refresh(String refreshToken) {
    RefreshToken stored = refreshTokenRepository
        .findByTokenHash(CryptoUtils.sha256Hex(refreshToken))
        .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "sessao_invalida",
            "Sessão inválida ou expirada. Faça login novamente."));
    if (stored.getRevogadoEm() != null || stored.getExpiraEm().isBefore(Instant.now())
        || !stored.getUser().isAtivo()) {
      throw new ApiException(HttpStatus.UNAUTHORIZED, "sessao_invalida",
          "Sessão inválida ou expirada. Faça login novamente.");
    }
    // Rotação: o refresh antigo é revogado e um novo par é emitido.
    stored.setRevogadoEm(Instant.now());
    refreshTokenRepository.save(stored);
    return issueTokens(stored.getUser());
  }

  @Transactional
  public void logout(String refreshToken) {
    refreshTokenRepository.findByTokenHash(CryptoUtils.sha256Hex(refreshToken))
        .ifPresent(stored -> {
          if (stored.getRevogadoEm() == null) {
            stored.setRevogadoEm(Instant.now());
            refreshTokenRepository.save(stored);
            auditService.registrar(atorTipoDe(stored.getUser()), stored.getUser().getId(),
                "logout", "sessao", null, null);
          }
        });
  }

  private AuthDtos.TokenResponse issueTokens(User user) {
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
    return new AuthDtos.TokenResponse(accessToken, refreshPlain, "Bearer", expiraEm,
        new AuthDtos.TokenResponse.UsuarioResumo(user.getId(), user.getPapel(), nome,
            patientId));
  }

  private static AtorTipo atorTipoDe(User user) {
    return user.getPapel() == PapelUsuario.MEDICO ? AtorTipo.MEDICO : AtorTipo.PACIENTE;
  }
}
