package br.com.oncotimeline.common;

import jakarta.persistence.OptimisticLockException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Converte exceções para o formato de erro do contrato (docs/openapi.yaml). */
@RestControllerAdvice
public class GlobalExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  @ExceptionHandler(ApiException.class)
  public ResponseEntity<ErrorResponse> handleApiException(ApiException ex,
      HttpServletRequest request) {
    log.info("ApiException {} {} -> {} {}", request.getMethod(), request.getRequestURI(),
        ex.getStatus().value(), ex.getCodigo());
    return ResponseEntity.status(ex.getStatus())
        .body(new ErrorResponse(
            new ErrorResponse.Erro(ex.getCodigo(), ex.getMessage(), ex.getDetalhes())));
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
    List<ErrorResponse.Detalhe> detalhes = ex.getBindingResult().getFieldErrors().stream()
        .map(this::toDetalhe)
        .toList();
    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
        .body(new ErrorResponse(new ErrorResponse.Erro("dados_invalidos",
            "Verifique os campos informados.", detalhes)));
  }

  @ExceptionHandler({
      MethodArgumentTypeMismatchException.class,
      HttpMessageNotReadableException.class
  })
  public ResponseEntity<ErrorResponse> handleInvalidRequest(Exception ex) {
    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
        .body(new ErrorResponse(new ErrorResponse.Erro("invalid_request",
            "Verifique os dados informados.")));
  }

  @ExceptionHandler({
      ObjectOptimisticLockingFailureException.class,
      OptimisticLockException.class
  })
  public ResponseEntity<ErrorResponse> handleOptimisticLock() {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(new ErrorResponse(new ErrorResponse.Erro("version_conflict",
            "Este registro foi alterado em outra tela. Reabra antes de salvar.")));
  }

  /**
   * The database slot trigger is the backstop for the five-slot rule; when
   * it fires (for example a registration racing slot changes) the client
   * gets the same 409 the service layer returns, never a 500. Other
   * integrity violations keep falling through to the generic handler.
   */
  @ExceptionHandler(DataIntegrityViolationException.class)
  public ResponseEntity<ErrorResponse> handleDataIntegrity(
      DataIntegrityViolationException ex) {
    for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
      String message = cause.getMessage();
      if (message != null && message.contains("5 vagas")) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
            .body(new ErrorResponse(new ErrorResponse.Erro("limite_vagas",
                "Você já ocupa as 5 vagas do piloto.")));
      }
    }
    log.error("Violação de integridade não tratada", ex);
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(new ErrorResponse(new ErrorResponse.Erro("erro_interno",
            "Erro interno. Tente novamente.")));
  }

  @ExceptionHandler(AccessDeniedException.class)
  public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex,
      HttpServletRequest request) {
    log.info("AccessDenied {} {} (usuário autenticado sem permissão)", request.getMethod(),
        request.getRequestURI());
    return ResponseEntity.status(HttpStatus.FORBIDDEN)
        .body(new ErrorResponse(
            new ErrorResponse.Erro("acesso_negado", "Você não tem acesso a este recurso.")));
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
    log.error("Erro interno não tratado", ex);
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(new ErrorResponse(new ErrorResponse.Erro("erro_interno",
            "Erro interno. Tente novamente.")));
  }

  private ErrorResponse.Detalhe toDetalhe(FieldError error) {
    String mensagem = error.getDefaultMessage() != null ? error.getDefaultMessage()
        : "Valor inválido.";
    return new ErrorResponse.Detalhe(error.getField(), mensagem);
  }
}
