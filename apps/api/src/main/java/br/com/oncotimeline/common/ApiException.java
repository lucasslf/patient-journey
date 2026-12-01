package br.com.oncotimeline.common;

import java.util.List;
import org.springframework.http.HttpStatus;

/**
 * Erro de API no formato do contrato (docs/openapi.yaml):
 * {@code {"erro": {"codigo": "...", "mensagem": "...", "detalhes": [...]}}}.
 */
public class ApiException extends RuntimeException {

  private final HttpStatus status;
  private final String codigo;
  private final List<ErrorResponse.Detalhe> detalhes;

  public ApiException(HttpStatus status, String codigo, String mensagem) {
    this(status, codigo, mensagem, null);
  }

  public ApiException(HttpStatus status, String codigo, String mensagem,
      List<ErrorResponse.Detalhe> detalhes) {
    super(mensagem);
    this.status = status;
    this.codigo = codigo;
    this.detalhes = detalhes;
  }

  public HttpStatus getStatus() {
    return status;
  }

  public String getCodigo() {
    return codigo;
  }

  public List<ErrorResponse.Detalhe> getDetalhes() {
    return detalhes;
  }

  // Atalhos para os erros do contrato.

  public static ApiException naoAutenticado() {
    return new ApiException(HttpStatus.UNAUTHORIZED, "nao_autenticado",
        "Autenticação necessária.");
  }

  public static ApiException acessoNegado() {
    return new ApiException(HttpStatus.FORBIDDEN, "acesso_negado",
        "Você não tem acesso a este recurso.");
  }

  public static ApiException naoEncontrado(String mensagem) {
    return new ApiException(HttpStatus.NOT_FOUND, "nao_encontrado", mensagem);
  }
}
