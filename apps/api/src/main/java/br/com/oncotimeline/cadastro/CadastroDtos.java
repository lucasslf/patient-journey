package br.com.oncotimeline.cadastro;

import br.com.oncotimeline.domain.SexoPaciente;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class CadastroDtos {

  private CadastroDtos() {
  }

  /** Campos do cadastro (PRD RF-03). */
  public record PacienteCadastro(
      @NotBlank(message = "Nome é obrigatório.")
      @Size(min = 2, message = "Nome deve ter ao menos 2 caracteres.")
      String nome,

      @NotNull(message = "Data de nascimento é obrigatória.")
      @Past(message = "Data de nascimento deve estar no passado.")
      LocalDate dataNascimento,

      @NotNull(message = "Sexo é obrigatório.")
      SexoPaciente sexo,

      @NotBlank(message = "Telefone é obrigatório.")
      String telefone,

      @NotBlank(message = "E-mail é obrigatório.")
      @Email(message = "E-mail inválido.")
      String email,

      @NotBlank(message = "Cidade é obrigatória.")
      String cidade,

      String diagnosticoInformado,
      String medicoAssistente,
      String servicoReferencia,

      @NotBlank(message = "Senha é obrigatória.")
      @Size(min = 12, max = 72, message = "Senha deve ter entre 12 e 72 caracteres.")
      String senha,

      @NotNull(message = "Consentimento é obrigatório.")
      @Valid
      Consentimento consentimento) {
  }

  public record Consentimento(
      @NotBlank(message = "Versão do termo é obrigatória.")
      String versaoTermo,

      @NotBlank(message = "Hash do texto é obrigatório.")
      String textoHash,

      @NotNull(message = "É necessário aceitar o termo de consentimento.")
      @AssertTrue(message = "É necessário aceitar o termo de consentimento.")
      Boolean aceito) {
  }

  public record ValidarConvite(boolean valido, String medicoNome, Instant expiraEm) {
  }

  public record CadastroResponse(
      UUID id,
      String nome,
      MedicoResumo medico,
      ConsentimentoResumo consentimento) {
  }

  public record MedicoResumo(UUID id, String nome) {
  }

  public record ConsentimentoResumo(String versaoTermo, Instant concedidoEm) {
  }
}
