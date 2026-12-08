package br.com.oncotimeline.audit;

import br.com.oncotimeline.domain.AuditLog;
import br.com.oncotimeline.domain.AuditLogRepository;
import br.com.oncotimeline.domain.AuditResultado;
import br.com.oncotimeline.domain.AtorTipo;
import br.com.oncotimeline.domain.Patient;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Escrita da trilha de auditoria (plano técnico §7.1). A tabela é
 * append-only no banco; aqui só se insere, nunca se edita ou apaga.
 */
@Service
public class AuditService {

  private final AuditLogRepository auditLogRepository;
  private final ObjectMapper objectMapper;

  public AuditService(AuditLogRepository auditLogRepository, ObjectMapper objectMapper) {
    this.auditLogRepository = auditLogRepository;
    this.objectMapper = objectMapper;
  }

  @Transactional
  public void registrar(AtorTipo atorTipo, UUID atorId, String acao, String resourceTipo,
      String resourceId, Patient patient, Map<String, Object> metadados,
      AuditResultado resultado) {
    AuditLog log = new AuditLog();
    log.setAtorTipo(atorTipo);
    log.setAtorId(atorId);
    log.setAcao(acao);
    log.setResourceTipo(resourceTipo);
    log.setResourceId(resourceId);
    log.setPatient(patient);
    log.setMetadados(toJson(metadados));
    log.setResultado(resultado);
    auditLogRepository.save(log);
  }

  /**
   * Audit that must survive the caller's rollback (failed login/password
   * change throw after auditing). Metadata must stay secret/PHI-free.
   */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void registrarInNewTransaction(AtorTipo atorTipo, UUID atorId, String acao,
      String resourceTipo, String resourceId, Patient patient,
      Map<String, Object> metadados, AuditResultado resultado) {
    registrar(atorTipo, atorId, acao, resourceTipo, resourceId, patient, metadados,
        resultado);
  }

  @Transactional
  public void registrar(AtorTipo atorTipo, UUID atorId, String acao, String resourceTipo,
      String resourceId, Patient patient) {
    registrar(atorTipo, atorId, acao, resourceTipo, resourceId, patient, Map.of(),
        AuditResultado.OK);
  }

  private String toJson(Map<String, Object> metadados) {
    if (metadados == null || metadados.isEmpty()) {
      return "{}";
    }
    try {
      return objectMapper.writeValueAsString(metadados);
    } catch (JsonProcessingException e) {
      return "{}";
    }
  }
}
