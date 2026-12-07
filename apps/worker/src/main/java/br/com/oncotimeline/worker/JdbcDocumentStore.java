package br.com.oncotimeline.worker;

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
import java.time.LocalDate;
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
      String sql = """
          UPDATE documents
             SET status = 'PROCESSING',
                 extraction_started_at = now(),
                 extraction_error = NULL,
                 extraction_claim_token = ?,
                 extraction_claimed_at = now()
           WHERE id = ?
             AND status IN ('RECEIVED', 'QUEUED', 'PROCESSING', 'FAILED')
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
                   status = 'EXTRACTED',
                   extracted_at = now(),
                   extraction_error = NULL,
                   extraction_claim_token = NULL,
                   extraction_claimed_at = NULL
             WHERE id = ? AND status = 'PROCESSING' AND extraction_claim_token = ?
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
          statement.setObject(5, document.id());
          statement.setObject(6, claimToken);
          if (statement.executeUpdate() == 0) {
            connection.rollback();
            return false;
          }
        }
        replaceLabResults(connection, document, extraction);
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
