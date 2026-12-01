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

  public record RefreshRequest(
      @NotBlank(message = "Refresh token é obrigatório.")
      String refreshToken) {
  }

  public record TokenResponse(
      String accessToken,
      String refreshToken,
      String tokenType,
      Instant expiraEm,
      UsuarioResumo usuario) {

    public record UsuarioResumo(
        UUID id,
        PapelUsuario papel,
        String nome,
        UUID patientId) {
    }
  }
}
