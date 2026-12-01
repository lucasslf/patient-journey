package br.com.oncotimeline.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.domain.PapelUsuario;
import br.com.oncotimeline.domain.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JwtServiceTest {

  private static final String SECRET = "segredo-de-teste-com-ao-menos-32-caracteres!!";

  private final JwtService jwtService = new JwtService(SECRET, 15);

  @Test
  void geraEValidaTokenComClaims() {
    User user = new User();
    user.setId(UUID.randomUUID());
    user.setPapel(PapelUsuario.MEDICO);

    String token = jwtService.generateAccessToken(user, null);
    Claims claims = jwtService.parseClaims(token);

    assertEquals(user.getId(), jwtService.extractUserId(claims));
    assertEquals(PapelUsuario.MEDICO, jwtService.extractPapel(claims));
    assertTrue(jwtService.extractPatientId(claims) == null);
  }

  @Test
  void tokenDePacienteCarregaPatientId() {
    User user = new User();
    user.setId(UUID.randomUUID());
    user.setPapel(PapelUsuario.PACIENTE);
    UUID patientId = UUID.randomUUID();

    String token = jwtService.generateAccessToken(user, patientId);
    Claims claims = jwtService.parseClaims(token);

    assertEquals(patientId, jwtService.extractPatientId(claims));
  }

  @Test
  void tokenComOutroSegredoFalha() {
    User user = new User();
    user.setId(UUID.randomUUID());
    user.setPapel(PapelUsuario.MEDICO);
    String token = jwtService.generateAccessToken(user, null);

    JwtService outroSegredo = new JwtService("outro-segredo-com-ao-menos-32-caracteres!!", 15);
    ApiException erro = assertThrows(ApiException.class,
        () -> outroSegredo.parseClaims(token));
    assertEquals("sessao_invalida", erro.getCodigo());
  }

  @Test
  void tokenExpiradoFalha() {
    Instant passado = Instant.now().minusSeconds(3600);
    String expirado = Jwts.builder()
        .subject(UUID.randomUUID().toString())
        .claim("papel", "medico")
        .issuedAt(Date.from(passado))
        .expiration(Date.from(passado))
        .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
        .compact();

    ApiException erro = assertThrows(ApiException.class,
        () -> jwtService.parseClaims(expirado));
    assertEquals("sessao_invalida", erro.getCodigo());
  }

  @Test
  void segredoCurtoRejeitadoNaConstrucao() {
    assertThrows(IllegalStateException.class, () -> new JwtService("curto", 15));
  }
}
