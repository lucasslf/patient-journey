package br.com.oncotimeline.invites;

import br.com.oncotimeline.domain.InviteStatus;
import br.com.oncotimeline.domain.InviteToken;
import java.time.Instant;
import java.util.UUID;

public final class InviteDtos {

  private InviteDtos() {
  }

  public record Convite(
      UUID id,
      InviteStatus status,
      String pacienteNome,
      Instant expiraEm,
      Instant revogadoEm,
      Instant usadoEm,
      Instant criadoEm) {

    public static Convite of(InviteToken invite) {
      return new Convite(
          invite.getId(),
          invite.getStatus(),
          invite.getPatient() != null ? invite.getPatient().getNome() : null,
          invite.getExpiraEm(),
          invite.getRevogadoEm(),
          invite.getUsadoEm(),
          invite.getCriadoEm());
    }
  }

  /**
   * Convite recém-criado: inclui o link com o token em claro, devolvido uma
   * única vez. A API nunca mostra o link novamente.
   */
  public record ConviteCriado(
      UUID id,
      InviteStatus status,
      String pacienteNome,
      Instant expiraEm,
      Instant revogadoEm,
      Instant usadoEm,
      Instant criadoEm,
      String link) {

    public static ConviteCriado of(InviteToken invite, String link) {
      return new ConviteCriado(
          invite.getId(),
          invite.getStatus(),
          invite.getPatient() != null ? invite.getPatient().getNome() : null,
          invite.getExpiraEm(),
          invite.getRevogadoEm(),
          invite.getUsadoEm(),
          invite.getCriadoEm(),
          link);
    }
  }
}
