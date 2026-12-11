package br.com.oncotimeline.worker;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.UUID;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest;

/**
 * Lambda entry point (java21 runtime, SQS trigger, batch_size=1). The
 * message body is exactly the document_id the API enqueued; everything else
 * is read from the database/S3. Wiring is built once per execution
 * environment from Terraform-provided environment variables; the database
 * password comes from Secrets Manager, never from the environment.
 */
public class ExtractionHandler implements RequestHandler<SQSEvent, Void> {

  private static volatile ExtractionService service;

  @Override
  public Void handleRequest(SQSEvent event, Context context) {
    for (SQSEvent.SQSMessage record : event.getRecords()) {
      UUID documentId = parseDocumentId(record.getBody());
      int receiveCount = receiveCount(record);
      service().process(documentId, receiveCount);
    }
    return null;
  }

  /** Body is the bare UUID; a {"document_id": ...} object is also accepted. */
  static UUID parseDocumentId(String body) {
    String trimmed = body == null ? "" : body.trim();
    try {
      return UUID.fromString(trimmed);
    } catch (IllegalArgumentException notBareUuid) {
      try {
        JsonNode node = new ObjectMapper().readTree(trimmed);
        JsonNode id = node.get("document_id");
        if (id == null) {
          id = node.get("documentId");
        }
        if (id != null && id.isTextual()) {
          return UUID.fromString(id.asText().trim());
        }
      } catch (IOException | IllegalArgumentException ignored) {
        // fall through to the poison-message error below
      }
      throw new IllegalArgumentException("SQS message body is not a document_id");
    }
  }

  static int receiveCount(SQSEvent.SQSMessage record) {
    String value = record.getAttributes() == null
        ? null
        : record.getAttributes().get("ApproximateReceiveCount");
    try {
      return value == null ? 1 : Integer.parseInt(value);
    } catch (NumberFormatException e) {
      return 1;
    }
  }

  private static ExtractionService service() {
    ExtractionService local = service;
    if (local == null) {
      synchronized (ExtractionHandler.class) {
        local = service;
        if (local == null) {
          local = buildService();
          service = local;
        }
      }
    }
    return local;
  }

  private static ExtractionService buildService() {
    String region = env("AWS_REGION", "sa-east-1");
    String bucket = requiredEnv("S3_DOCUMENTS_BUCKET");
    int maxReceiveCount = Integer.parseInt(env("MAX_RECEIVE_COUNT", "5"));

    JsonNode secret = dbSecret(region);
    JdbcDocumentStore store = new JdbcDocumentStore(
        jdbcUrl(), secret.get("username").asText(), secret.get("password").asText());
    S3Client s3 = S3Client.builder().region(Region.of(region)).build();

    return new ExtractionService(
        store,
        document -> {
          try {
            return s3.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(document.storageKey())
                    .versionId(document.storageVersionId())
                    .build())
                .asByteArray();
          } catch (NoSuchKeyException e) {
            // M17: the stored original is gone; redelivery cannot fix it.
            throw new ExtractionFailure("stored_object_missing",
                "O arquivo armazenado não foi encontrado. Envie o documento novamente.");
          } catch (S3Exception e) {
            if (e.statusCode() == 403 || e.statusCode() == 404) {
              throw new ExtractionFailure("stored_object_missing",
                  "O arquivo armazenado não foi encontrado. Envie o documento novamente.");
            }
            throw e;
          }
        },
        new ContentPreparer(),
        extractor(region),
        new ExtractionOutputParser(),
        maxReceiveCount);
  }

  /**
   * EXTRACTION_PROVIDER selects the model provider: "gemini" (pilot
   * default, direct Gemini Flash API) or "bedrock" (kept for later).
   */
  private static Extractor extractor(String region) {
    String provider = env("EXTRACTION_PROVIDER", "gemini").toLowerCase();
    return switch (provider) {
      case "gemini" -> new GeminiExtractor(
          env("GEMINI_MODEL_ID", "gemini-3.8-flash"), geminiApiKey(region));
      case "bedrock" -> new BedrockExtractor(region, requiredEnv("BEDROCK_MODEL_ID"));
      default -> throw new IllegalStateException(
          "Unknown EXTRACTION_PROVIDER: " + provider);
    };
  }

  // The Gemini API key lives in Secrets Manager (placeholder created by
  // Terraform; the real value is set out of band, never committed). The
  // secret may be the raw key or JSON {"apiKey": "..."} / {"api_key": "..."}.
  private static String geminiApiKey(String region) {
    String fromEnv = System.getenv("GEMINI_API_KEY");
    if (fromEnv != null && !fromEnv.isBlank()) {
      return fromEnv.trim();
    }
    String secretArn = requiredEnv("GEMINI_API_KEY_SECRET_ARN");
    try (SecretsManagerClient secrets = SecretsManagerClient.builder()
        .region(Region.of(region)).build()) {
      String secretString = secrets.getSecretValue(
          GetSecretValueRequest.builder().secretId(secretArn).build()).secretString();
      if (secretString == null || secretString.isBlank()
          || secretString.contains("REPLACE_ME")) {
        throw new IllegalStateException(
            "Gemini API key secret is still the Terraform placeholder");
      }
      String trimmed = secretString.trim();
      if (trimmed.startsWith("{")) {
        JsonNode node = new ObjectMapper().readTree(trimmed);
        JsonNode key = node.hasNonNull("apiKey") ? node.get("apiKey") : node.get("api_key");
        if (key == null || key.asText().isBlank()) {
          throw new IllegalStateException("Gemini API key secret JSON has no apiKey");
        }
        return key.asText().trim();
      }
      return trimmed;
    } catch (IOException e) {
      throw new IllegalStateException("Could not read Gemini API key secret", e);
    }
  }

  // The RDS master secret is JSON: username/password/host/port/dbname
  // (infra/terraform/modules/rds). Host/name also arrive as env vars.
  private static JsonNode dbSecret(String region) {
    String secretArn = requiredEnv("DB_SECRET_ARN");
    try (SecretsManagerClient secrets = SecretsManagerClient.builder()
        .region(Region.of(region)).build()) {
      String secretString = secrets.getSecretValue(
          GetSecretValueRequest.builder().secretId(secretArn).build()).secretString();
      return new ObjectMapper().readTree(secretString);
    } catch (IOException e) {
      throw new IllegalStateException("Could not read database secret", e);
    }
  }

  private static String jdbcUrl() {
    String host = requiredEnv("DB_HOST");
    String port = env("DB_PORT", "5432");
    String name = requiredEnv("DB_NAME");
    // rds.force_ssl=1 in the parameter group; require TLS explicitly.
    return "jdbc:postgresql://" + host + ":" + port + "/" + name + "?sslmode=require";
  }

  private static String env(String name, String fallback) {
    String value = System.getenv(name);
    return value == null || value.isBlank() ? fallback : value.trim();
  }

  private static String requiredEnv(String name) {
    String value = System.getenv(name);
    if (value == null || value.isBlank()) {
      throw new IllegalStateException("Missing required environment variable " + name);
    }
    return value.trim();
  }
}
