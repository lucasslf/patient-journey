package br.com.oncotimeline.security;

import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.domain.PapelUsuario;
import br.com.oncotimeline.domain.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * JWT curto (15 min) assinado com HS256. O segredo vem do Secrets Manager
 * (mínimo 32 caracteres). O refresh token (opaco, no banco) renova o par.
 */
@Service
public class JwtService {

  private static final String CLAIM_PAPEL = "papel";
  private static final String CLAIM_PATIENT_ID = "patient_id";

  private final SecretKey key;
  private final long accessValidityMinutes;

  public JwtService(
      @Value("${app.jwt.secret}") String secret,
      @Value("${app.jwt.access-token-validity-minutes:15}") long accessValidityMinutes) {
    if (secret == null || secret.length() < 32) {
      throw new IllegalStateException(
          "JWT_SECRET precisa ter ao menos 32 caracteres (ver Secrets Manager).");
    }
    this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    this.accessValidityMinutes = accessValidityMinutes;
  }

  public long getAccessValidityMinutes() {
    return accessValidityMinutes;
  }

  public String generateAccessToken(User user, UUID patientId) {
    Instant now = Instant.now();
    var builder = Jwts.builder()
        .subject(user.getId().toString())
        .claim(CLAIM_PAPEL, user.getPapel().getLabel())
        .issuedAt(Date.from(now))
        .expiration(Date.from(now.plusSeconds(accessValidityMinutes * 60)));
    if (patientId != null) {
      builder.claim(CLAIM_PATIENT_ID, patientId.toString());
    }
    return builder.signWith(key).compact();
  }

  public Claims parseClaims(String token) {
    try {
      return Jwts.parser()
          .verifyWith(key)
          .build()
          .parseSignedClaims(token)
          .getPayload();
    } catch (JwtException | IllegalArgumentException e) {
      throw new ApiException(HttpStatus.UNAUTHORIZED, "sessao_invalida",
          "Sessão inválida ou expirada. Faça login novamente.");
    }
  }

  public UUID extractUserId(Claims claims) {
    return UUID.fromString(claims.getSubject());
  }

  public PapelUsuario extractPapel(Claims claims) {
    return PapelUsuario.fromLabel(claims.get(CLAIM_PAPEL, String.class));
  }

  public UUID extractPatientId(Claims claims) {
    String patientId = claims.get(CLAIM_PATIENT_ID, String.class);
    return patientId != null ? UUID.fromString(patientId) : null;
  }
}
