package br.com.oncotimeline.worker;

import br.com.oncotimeline.documents.CriticalLabAlertEvaluator;
import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.DocumentStatus;
import br.com.oncotimeline.documents.LabResultNormalizer.NormalizedLabResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * JDBC implementation of {@link DocumentStore}. Plain SQL, one short
 * transaction per operation; the model call happens outside any transaction
 * while the claim lease (extraction_claim_token, V4 migration) protects the
 * document from duplicate deliveries.
 */
public class JdbcDocumentStore implements DocumentStore {

  /** Lease length: above the 150s Lambda timeout, below the 900s visibility. */
  static final int CLAIM_LEASE_SECONDS = 300;

  private final String jdbcUrl;
  private final String username;
  private final String password;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public JdbcDocumentStore(String jdbcUrl, String username, String password) {
    this.jdbcUrl = jdbcUrl;
    this.username = username;
    this.password = password;
  }

  @Override
  public Claim claim(UUID documentId, UUID claimToken) {
    try (Connection connection = connect()) {
      WorkerDocument current = find(connection, documentId);
      if (current == null) {
        return Claim.of(ClaimOutcome.NOT_FOUND);
      }
      switch (current.status()) {
        case EXTRACTED, CONFIRMED -> {
          return Claim.of(ClaimOutcome.ALREADY_DONE);
        }
        case PENDING_UPLOAD, UPLOAD_EXPIRED -> {
          return Claim.of(ClaimOutcome.NOT_READY);
        }
        default -> {
          // RECEIVED (message beat the API's markQueued), QUEUED,
          // PROCESSING (stale lease), FAILED (manual reprocess).
        }
      }
      if (!privacyAllowsProcessing(connection, current.patientId())) {
        return Claim.of(ClaimOutcome.BLOCKED_BY_PRIVACY);
      }
      String sql = """
          UPDATE documents
             SET status = 'PROCESSING',
                 extraction_started_at = now(),
                 extraction_attempts = extraction_attempts + 1,
                 extraction_error = NULL,
                 extraction_claim_token = ?,
                 extraction_claimed_at = now()
           WHERE id = ?
             AND status IN ('RECEIVED', 'QUEUED', 'PROCESSING', 'FAILED')
             AND EXISTS (
               SELECT 1 FROM patients p
               JOIN consent_records c ON c.patient_id = p.id
               WHERE p.id = documents.patient_id
                 AND p.deletion_requested_at IS NULL
                 AND c.revogado_em IS NULL)
             AND (extraction_claim_token IS NULL
                  OR extraction_claimed_at < now() - (? * interval '1 second'))
          """;
      try (PreparedStatement statement = connection.prepareStatement(sql)) {
        statement.setObject(1, claimToken);
        statement.setObject(2, documentId);
        statement.setInt(3, CLAIM_LEASE_SECONDS);
        if (statement.executeUpdate() == 0) {
          return Claim.of(ClaimOutcome.IN_PROGRESS);
        }
      }
      return new Claim(ClaimOutcome.CLAIMED, current);
    } catch (SQLException e) {
      throw new IllegalStateException("Could not claim document for extraction", e);
    }
  }

  @Override
  public boolean complete(
      WorkerDocument document, UUID claimToken, ParsedExtraction extraction,
      Map<String, Object> auditMetadata) {
    try (Connection connection = connect()) {
      connection.setAutoCommit(false);
      try {
        String sql = """
            UPDATE documents
               SET category = COALESCE(category, ?::document_category),
                   document_date = COALESCE(document_date, ?),
                   objective_data = ?::jsonb,
                   doctor_only_data = ?::jsonb,
                   extraction_legibility = ?,
                   status = 'EXTRACTED',
                   extracted_at = now(),
                   extraction_error = NULL,
                   extraction_claim_token = NULL,
                   extraction_claimed_at = NULL
             WHERE id = ? AND status = 'PROCESSING' AND extraction_claim_token = ?
               AND EXISTS (
                 SELECT 1 FROM patients p
                 JOIN consent_records c ON c.patient_id = p.id
                 WHERE p.id = documents.patient_id
                   AND p.deletion_requested_at IS NULL
                   AND c.revogado_em IS NULL)
            """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
          statement.setString(1, extraction.category().name());
          if (extraction.documentDate() == null) {
            statement.setNull(2, Types.DATE);
          } else {
            statement.setDate(2, Date.valueOf(extraction.documentDate()));
          }
          statement.setString(3, extraction.objectiveDataJson());
          statement.setString(4, extraction.doctorOnlyDataJson());
          statement.setString(5, extraction.legibility());
          statement.setObject(6, document.id());
          statement.setObject(7, claimToken);
          if (statement.executeUpdate() == 0) {
            connection.rollback();
            return false;
          }
        }
        replaceLabResults(connection, document, extraction);
        reconcileLabAlerts(connection, document, extraction);
        audit(connection, document, "document.extraction_completed", "OK", auditMetadata);
        connection.commit();
        return true;
      } catch (SQLException e) {
        connection.rollback();
        throw e;
      }
    } catch (SQLException e) {
      throw new IllegalStateException("Could not store extraction result", e);
    }
  }

  @Override
  public boolean fail(
      WorkerDocument document, UUID claimToken, String safeErrorMessage,
      Map<String, Object> auditMetadata) {
    try (Connection connection = connect()) {
      connection.setAutoCommit(false);
      try {
        String sql = """
            UPDATE documents
               SET status = 'FAILED',
                   extraction_error = ?,
                   extraction_claim_token = NULL,
                   extraction_claimed_at = NULL
             WHERE id = ? AND status = 'PROCESSING' AND extraction_claim_token = ?
               AND EXISTS (
                 SELECT 1 FROM patients p
                 JOIN consent_records c ON c.patient_id = p.id
                 WHERE p.id = documents.patient_id
                   AND p.deletion_requested_at IS NULL
                   AND c.revogado_em IS NULL)
            """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
          statement.setString(1, safeErrorMessage);
          statement.setObject(2, document.id());
          statement.setObject(3, claimToken);
          if (statement.executeUpdate() == 0) {
            connection.rollback();
            return false;
          }
        }
        resolveLabAlertsForFailedExtraction(connection, document);
        audit(connection, document, "document.extraction_failed", "ERRO", auditMetadata);
        connection.commit();
        return true;
      } catch (SQLException e) {
        connection.rollback();
        throw e;
      }
    } catch (SQLException e) {
      throw new IllegalStateException("Could not record extraction failure", e);
    }
  }

  @Override
  public boolean privacyAllowsProcessing(WorkerDocument document) {
    try (Connection connection = connect()) {
      return privacyAllowsProcessing(connection, document.patientId());
    } catch (SQLException e) {
      throw new IllegalStateException("Could not recheck consent before model call", e);
    }
  }

  private boolean privacyAllowsProcessing(Connection connection, UUID patientId)
      throws SQLException {
    String sql = """
        SELECT 1 FROM patients p
        JOIN consent_records c ON c.patient_id = p.id
        WHERE p.id = ? AND p.deletion_requested_at IS NULL AND c.revogado_em IS NULL
        """;
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setObject(1, patientId);
      try (ResultSet rows = statement.executeQuery()) {
        return rows.next();
      }
    }
  }

  private WorkerDocument find(Connection connection, UUID documentId) throws SQLException {
    String sql = """
        SELECT id, patient_id, category, document_date, content_type, size_bytes,
               storage_key, storage_version_id, status
          FROM documents WHERE id = ?
        """;
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setObject(1, documentId);
      try (ResultSet rows = statement.executeQuery()) {
        if (!rows.next()) {
          return null;
        }
        String category = rows.getString("category");
        Date documentDate = rows.getDate("document_date");
        return new WorkerDocument(
            rows.getObject("id", UUID.class),
            rows.getObject("patient_id", UUID.class),
            category == null ? null : DocumentCategory.valueOf(category),
            documentDate == null ? null : documentDate.toLocalDate(),
            rows.getString("content_type"),
            rows.getLong("size_bytes"),
            rows.getString("storage_key"),
            rows.getString("storage_version_id"),
            DocumentStatus.valueOf(rows.getString("status")));
      }
    }
  }

  private void replaceLabResults(
      Connection connection, WorkerDocument document, ParsedExtraction extraction)
      throws SQLException {
    try (PreparedStatement delete = connection.prepareStatement(
        "DELETE FROM lab_results WHERE document_id = ?")) {
      delete.setObject(1, document.id());
      delete.executeUpdate();
    }
    String sql = """
        INSERT INTO lab_results (
            document_id, patient_id, parameter_code, parameter_name, value_numeric,
            value_text, comparator, unit, original_value, original_unit,
            reference_low, reference_high, reference_text, result_date)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """;
    try (PreparedStatement insert = connection.prepareStatement(sql)) {
      for (NormalizedLabResult result : extraction.labResults()) {
        insert.setObject(1, document.id());
        insert.setObject(2, document.patientId());
        insert.setString(3, result.parameterCode());
        insert.setString(4, result.parameterName());
        insert.setBigDecimal(5, result.valueNumeric());
        insert.setString(6, result.valueText());
        insert.setString(7, result.comparator());
        insert.setString(8, result.unit());
        insert.setString(9, result.originalValue());
        insert.setString(10, result.originalUnit());
        insert.setBigDecimal(11, result.referenceLow());
        insert.setBigDecimal(12, result.referenceHigh());
        insert.setString(13, result.referenceText());
        LocalDate resultDate = result.resultDate();
        if (resultDate == null) {
          insert.setNull(14, Types.DATE);
        } else {
          insert.setDate(14, Date.valueOf(resultDate));
        }
        insert.addBatch();
      }
      insert.executeBatch();
    }
  }


  /**
   * Phase 4 badge-only alerts: evaluated in the same transaction that stores
   * extraction, so a critical result badges the linked doctor immediately
   * (source state EXTRACTED, before patient confirmation). Reconciliation is
   * idempotent per document + rule; corrections in the API reconcile again.
   */
  private void reconcileLabAlerts(
      Connection connection, WorkerDocument document, ParsedExtraction extraction)
      throws SQLException {
    UUID doctorId = doctorId(connection, document.patientId());
    Map<String, UUID> labResultIds = labResultIds(connection, document.id());
    Map<String, CriticalLabAlertEvaluator.Candidate> candidates = new LinkedHashMap<>();
    Map<String, NormalizedLabResult> candidateResults = new LinkedHashMap<>();
    for (NormalizedLabResult result : extraction.labResults()) {
      CriticalLabAlertEvaluator.evaluate(result)
          .ifPresent(candidate -> {
            candidates.put(candidate.ruleCode(), candidate);
            candidateResults.put(candidate.ruleCode(), result);
          });
    }

    Map<String, OpenAlert> openByRule = openAlerts(connection, document.id());
    for (CriticalLabAlertEvaluator.Candidate candidate : candidates.values()) {
      UUID labResultId = labResultIds.get(candidate.parameterCode() + "|" + candidate.unit());
      OpenAlert existing = openByRule.remove(candidate.ruleCode());
      NormalizedLabResult source = candidateResults.get(candidate.ruleCode());
      if (existing == null) {
        if (suppressCreation(connection, document, candidate, source)) {
          continue;
        }
        UUID alertId = insertLabAlert(
            connection, document, doctorId, labResultId, candidate, source, extraction);
        auditLabAlert(connection, document, alertId, "lab_alert.created",
            Map.of("ruleCode", candidate.ruleCode()));
      } else if (snapshotChanged(existing, labResultId, candidate)) {
        boolean reactivate = "ACKNOWLEDGED".equals(existing.status())
            && materiallyWorse(existing.valueNumeric(), candidate.valueNumeric());
        updateLabAlert(connection, existing.id(), labResultId, candidate, source,
            extraction, reactivate);
        auditLabAlert(connection, document, existing.id(),
            reactivate ? "lab_alert.reactivated" : "lab_alert.updated",
            Map.of("ruleCode", candidate.ruleCode()));
      }
    }

    for (OpenAlert stale : openByRule.values()) {
      boolean resultStillPresent = extraction.labResults().stream()
          .anyMatch(result -> result.parameterCode().equals(stale.parameterCode()));
      String reason = resultStillPresent ? "CORRECTED_VALUE" : "RESULT_REMOVED";
      resolveLabAlert(connection, stale.id(), reason);
      auditLabAlert(connection, document, stale.id(), "lab_alert.auto_resolved",
          Map.of("ruleCode", stale.ruleCode(), "reason", reason.toLowerCase()));
    }
  }

  private void resolveLabAlertsForFailedExtraction(
      Connection connection, WorkerDocument document) throws SQLException {
    for (OpenAlert alert : openAlerts(connection, document.id()).values()) {
      resolveLabAlert(connection, alert.id(), "EXTRACTION_FAILED");
      auditLabAlert(connection, document, alert.id(), "lab_alert.auto_resolved",
          Map.of("ruleCode", alert.ruleCode(), "reason", "extraction_failed"));
    }
  }

  private UUID doctorId(Connection connection, UUID patientId) throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement(
        "SELECT doctor_id FROM patients WHERE id = ?")) {
      statement.setObject(1, patientId);
      try (ResultSet rows = statement.executeQuery()) {
        if (!rows.next()) {
          throw new SQLException("Patient not found for lab alert evaluation");
        }
        return rows.getObject("doctor_id", UUID.class);
      }
    }
  }

  private Map<String, UUID> labResultIds(Connection connection, UUID documentId)
      throws SQLException {
    Map<String, UUID> ids = new LinkedHashMap<>();
    try (PreparedStatement statement = connection.prepareStatement(
        "SELECT id, parameter_code, unit FROM lab_results WHERE document_id = ?")) {
      statement.setObject(1, documentId);
      try (ResultSet rows = statement.executeQuery()) {
        while (rows.next()) {
          ids.put(
              rows.getString("parameter_code") + "|" + rows.getString("unit"),
              rows.getObject("id", UUID.class));
        }
      }
    }
    return ids;
  }

  private Map<String, OpenAlert> openAlerts(Connection connection, UUID documentId)
      throws SQLException {
    Map<String, OpenAlert> alerts = new LinkedHashMap<>();
    String sql = """
        SELECT id, lab_result_id, rule_code, parameter_code, parameter_name,
               value_numeric, comparator, unit, threshold_numeric, source_state,
               status::text AS status
          FROM lab_alerts
         WHERE document_id = ? AND status IN ('ACTIVE', 'ACKNOWLEDGED')
        """;
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setObject(1, documentId);
      try (ResultSet rows = statement.executeQuery()) {
        while (rows.next()) {
          OpenAlert alert = new OpenAlert(
              rows.getObject("id", UUID.class),
              rows.getObject("lab_result_id", UUID.class),
              rows.getString("rule_code"),
              rows.getString("parameter_code"),
              rows.getString("parameter_name"),
              rows.getBigDecimal("value_numeric"),
              rows.getString("comparator"),
              rows.getString("unit"),
              rows.getBigDecimal("threshold_numeric"),
              rows.getString("source_state"),
              rows.getString("status"));
          alerts.put(alert.ruleCode(), alert);
        }
      }
    }
    return alerts;
  }

  private boolean snapshotChanged(
      OpenAlert existing, UUID labResultId, CriticalLabAlertEvaluator.Candidate candidate) {
    return !java.util.Objects.equals(existing.labResultId(), labResultId)
        || !existing.parameterName().equals(candidate.parameterName())
        || existing.valueNumeric().compareTo(candidate.valueNumeric()) != 0
        || !existing.comparator().equals(candidate.comparator())
        || !existing.unit().equals(candidate.unit())
        || existing.thresholdNumeric().compareTo(candidate.threshold()) != 0
        || !"EXTRACTED".equals(existing.sourceState());
  }

  private UUID insertLabAlert(
      Connection connection,
      WorkerDocument document,
      UUID doctorId,
      UUID labResultId,
      CriticalLabAlertEvaluator.Candidate candidate,
      NormalizedLabResult source,
      ParsedExtraction extraction) throws SQLException {
    String sql = """
        INSERT INTO lab_alerts (
            patient_id, doctor_id, document_id, lab_result_id, rule_code,
            parameter_code, parameter_name, value_numeric, comparator, unit,
            threshold_numeric, status, source_state,
            extraction_legibility, original_unit, result_date)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', 'EXTRACTED', ?, ?, ?)
        RETURNING id
        """;
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setObject(1, document.patientId());
      statement.setObject(2, doctorId);
      statement.setObject(3, document.id());
      statement.setObject(4, labResultId);
      statement.setString(5, candidate.ruleCode());
      statement.setString(6, candidate.parameterCode());
      statement.setString(7, candidate.parameterName());
      statement.setBigDecimal(8, candidate.valueNumeric());
      statement.setString(9, candidate.comparator());
      statement.setString(10, candidate.unit());
      statement.setBigDecimal(11, candidate.threshold());
      statement.setString(12, extraction.legibility());
      statement.setString(13, source == null ? null : source.originalUnit());
      LocalDate resultDate = source != null && source.resultDate() != null
          ? source.resultDate() : extraction.documentDate();
      if (resultDate == null) {
        statement.setNull(14, Types.DATE);
      } else {
        statement.setDate(14, Date.valueOf(resultDate));
      }
      try (ResultSet rows = statement.executeQuery()) {
        rows.next();
        return rows.getObject("id", UUID.class);
      }
    }
  }

  private void updateLabAlert(
      Connection connection,
      UUID alertId,
      UUID labResultId,
      CriticalLabAlertEvaluator.Candidate candidate,
      NormalizedLabResult source,
      ParsedExtraction extraction,
      boolean reactivate) throws SQLException {
    String sql = """
        UPDATE lab_alerts
           SET lab_result_id = ?,
               parameter_name = ?,
               value_numeric = ?,
               comparator = ?,
               unit = ?,
               threshold_numeric = ?,
               source_state = 'EXTRACTED',
               extraction_legibility = ?,
               original_unit = ?,
               result_date = ?,
               status = CASE WHEN ? THEN 'ACTIVE'::lab_alert_status ELSE status END,
               acknowledged_at = CASE WHEN ? THEN NULL ELSE acknowledged_at END,
               acknowledged_by = CASE WHEN ? THEN NULL ELSE acknowledged_by END
         WHERE id = ?
        """;
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setObject(1, labResultId);
      statement.setString(2, candidate.parameterName());
      statement.setBigDecimal(3, candidate.valueNumeric());
      statement.setString(4, candidate.comparator());
      statement.setString(5, candidate.unit());
      statement.setBigDecimal(6, candidate.threshold());
      statement.setString(7, extraction.legibility());
      statement.setString(8, source == null ? null : source.originalUnit());
      LocalDate resultDate = source != null && source.resultDate() != null
          ? source.resultDate() : extraction.documentDate();
      if (resultDate == null) {
        statement.setNull(9, Types.DATE);
      } else {
        statement.setDate(9, Date.valueOf(resultDate));
      }
      statement.setBoolean(10, reactivate);
      statement.setBoolean(11, reactivate);
      statement.setBoolean(12, reactivate);
      statement.setObject(13, alertId);
      statement.executeUpdate();
    }
  }

  private void resolveLabAlert(Connection connection, UUID alertId, String reason)
      throws SQLException {
    String sql = """
        UPDATE lab_alerts
           SET status = 'RESOLVED',
               resolved_at = now(),
               resolved_by = NULL,
               resolution_reason = ?::lab_alert_resolution_reason
         WHERE id = ? AND status IN ('ACTIVE', 'ACKNOWLEDGED')
        """;
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setString(1, reason);
      statement.setObject(2, alertId);
      statement.executeUpdate();
    }
  }

  private void auditLabAlert(
      Connection connection,
      WorkerDocument document,
      UUID alertId,
      String action,
      Map<String, Object> metadata) throws SQLException {
    String sql = """
        INSERT INTO audit_log (
            ator_tipo, ator_id, acao, resource_tipo, resource_id, patient_id,
            metadados, resultado)
        VALUES ('SISTEMA'::ator_tipo, NULL, ?, 'lab_alert', ?, ?, ?::jsonb,
                'OK'::audit_resultado)
        """;
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setString(1, action);
      statement.setString(2, alertId.toString());
      statement.setObject(3, document.patientId());
      statement.setString(4, metadataJson(metadata));
      statement.executeUpdate();
    }
  }

  private record OpenAlert(
      UUID id,
      UUID labResultId,
      String ruleCode,
      String parameterCode,
      String parameterName,
      BigDecimal valueNumeric,
      String comparator,
      String unit,
      BigDecimal thresholdNumeric,
      String sourceState,
      String status) {
  }

  static boolean materiallyWorse(BigDecimal previous, BigDecimal current) {
    return previous != null && current != null && previous.signum() > 0
        && current.compareTo(previous.multiply(new BigDecimal("0.8"))) <= 0;
  }

  /** M5/M9: no resurrection, duplicate-exam, or stale fresh badges. */
  private boolean suppressCreation(
      Connection connection, WorkerDocument document,
      CriticalLabAlertEvaluator.Candidate candidate, NormalizedLabResult source)
      throws SQLException {
    LocalDate resultDate = source != null ? source.resultDate() : null;
    String resolvedSql = """
        SELECT value_numeric FROM lab_alerts
         WHERE document_id = ? AND rule_code = ? AND status = 'RESOLVED'
         ORDER BY resolved_at DESC NULLS LAST, id DESC LIMIT 1
        """;
    try (PreparedStatement statement = connection.prepareStatement(resolvedSql)) {
      statement.setObject(1, document.id());
      statement.setString(2, candidate.ruleCode());
      try (ResultSet rows = statement.executeQuery()) {
        if (rows.next()
            && !materiallyWorse(rows.getBigDecimal(1), candidate.valueNumeric())) {
          return true;
        }
      }
    }
    if (resultDate == null) {
      return false;
    }
    String duplicateSql = """
        SELECT 1 FROM lab_alerts
         WHERE patient_id = ? AND rule_code = ? AND value_numeric = ?
           AND comparator = ? AND unit = ? AND result_date = ?
           AND status IN ('ACTIVE', 'ACKNOWLEDGED') AND document_id <> ?
        """;
    try (PreparedStatement statement = connection.prepareStatement(duplicateSql)) {
      statement.setObject(1, document.patientId());
      statement.setString(2, candidate.ruleCode());
      statement.setBigDecimal(3, candidate.valueNumeric());
      statement.setString(4, candidate.comparator());
      statement.setString(5, candidate.unit());
      statement.setDate(6, Date.valueOf(resultDate));
      statement.setObject(7, document.id());
      try (ResultSet rows = statement.executeQuery()) {
        if (rows.next()) {
          return true;
        }
      }
    }
    String staleSql = """
        SELECT 1 FROM lab_results
         WHERE patient_id = ? AND parameter_code = ? AND unit = ?
           AND comparator = '=' AND value_numeric >= ? AND result_date > ?
        """;
    try (PreparedStatement statement = connection.prepareStatement(staleSql)) {
      statement.setObject(1, document.patientId());
      statement.setString(2, candidate.parameterCode());
      statement.setString(3, candidate.unit());
      statement.setBigDecimal(4, candidate.threshold());
      statement.setDate(5, Date.valueOf(resultDate));
      try (ResultSet rows = statement.executeQuery()) {
        return rows.next();
      }
    }
  }

  private void audit(
      Connection connection, WorkerDocument document, String action, String result,
      Map<String, Object> metadata) throws SQLException {
    String sql = """
        INSERT INTO audit_log (
            ator_tipo, ator_id, acao, resource_tipo, resource_id, patient_id,
            metadados, resultado)
        VALUES ('SISTEMA'::ator_tipo, NULL, ?, 'document', ?, ?, ?::jsonb,
                ?::audit_resultado)
        """;
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setString(1, action);
      statement.setString(2, document.id().toString());
      statement.setObject(3, document.patientId());
      statement.setString(4, metadataJson(metadata));
      statement.setString(5, result);
      statement.executeUpdate();
    }
  }

  private String metadataJson(Map<String, Object> metadata) {
    try {
      return objectMapper.writeValueAsString(metadata == null ? Map.of() : metadata);
    } catch (JsonProcessingException e) {
      return "{}";
    }
  }

  private Connection connect() throws SQLException {
    Connection connection = DriverManager.getConnection(jdbcUrl, username, password);
    try (var statement = connection.createStatement()) {
      statement.execute("SET statement_timeout = '30s'");
    }
    return connection;
  }
}
