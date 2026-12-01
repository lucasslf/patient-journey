package br.com.oncotimeline.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Corpo de erro da API, conforme docs/openapi.yaml (#/components/schemas/Erro). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(Erro erro) {

  public record Erro(String codigo, String mensagem, List<Detalhe> detalhes) {
    public Erro(String codigo, String mensagem) {
      this(codigo, mensagem, null);
    }
  }

  public record Detalhe(String campo, String mensagem) {
  }
}
