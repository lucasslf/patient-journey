package br.com.oncotimeline.documents;

import br.com.oncotimeline.common.ApiException;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.SqsClientBuilder;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/** SQS implementation; the message body is exactly the document id. */
@Component
public class AwsExtractionQueue implements ExtractionQueue {

  private final DocumentProperties properties;
  private volatile SqsClient sqsClient;

  public AwsExtractionQueue(DocumentProperties properties) {
    this.properties = properties;
  }

  @Override
  public void enqueue(UUID documentId) {
    if (properties.queueUrl().isBlank()) {
      throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "queue_unavailable",
          "A fila de processamento não está disponível no momento.");
    }
    sqsClient().sendMessage(SendMessageRequest.builder()
        .queueUrl(properties.queueUrl())
        .messageBody(documentId.toString())
        .build());
  }

  private SqsClient sqsClient() {
    SqsClient local = sqsClient;
    if (local == null) {
      synchronized (this) {
        local = sqsClient;
        if (local == null) {
          SqsClientBuilder builder = SqsClient.builder()
              .region(Region.of(properties.region()))
              .credentialsProvider(DefaultCredentialsProvider.create());
          if (!properties.endpoint().isBlank()) {
            builder.endpointOverride(URI.create(properties.endpoint()));
          }
          local = builder.build();
          sqsClient = local;
        }
      }
    }
    return local;
  }
}
