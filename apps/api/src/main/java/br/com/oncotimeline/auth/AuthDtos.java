package br.com.oncotimeline.auth;

import br.com.oncotimeline.domain.PapelUsuario;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class AuthDtos {

  private AuthDtos() {
  }

  public record LoginRequest(
      @NotBlank(message = "E-mail é obrigatório.")
      @Email(message = "E-mail inválido.")
      String email,

      @NotBlank(message = "Senha é obrigatória.")
      @Size(min = 8, message = "Senha deve ter ao menos 8 caracteres.")
      String senha) {
  }

  public record ChangePasswordRequest(
      @NotBlank(message = "Informe sua senha atual.")
      String senhaAtual,

      @NotBlank(message = "Informe a nova senha.")
      @Size(min = 12, max = 72,
          message = "A nova senha deve ter entre 12 e 72 caracteres.")
      String novaSenha,

      @NotBlank(message = "Confirme a nova senha.")
      String confirmacaoNovaSenha) {
  }

  /**
   * Access-token response. The rotating refresh token is deliberately not
   * part of this JSON: it only travels in an HttpOnly cookie scoped to
   * /api/auth (see AuthCookieManager).
   */
  public record TokenResponse(
      String accessToken,
      String tokenType,
      Instant expiraEm,
      UsuarioResumo usuario) {

    public record UsuarioResumo(
        UUID id,
        PapelUsuario papel,
        String nome,
        UUID patientId,
        boolean mustChangePassword) {
    }
  }
}
