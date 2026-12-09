package br.com.oncotimeline.worker;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.DocumentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.DocumentFormat;
import software.amazon.awssdk.services.bedrockruntime.model.DocumentSource;
import software.amazon.awssdk.services.bedrockruntime.model.ImageBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ImageFormat;
import software.amazon.awssdk.services.bedrockruntime.model.ImageSource;
import software.amazon.awssdk.services.bedrockruntime.model.InferenceConfiguration;
import software.amazon.awssdk.services.bedrockruntime.model.JsonSchemaDefinition;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.OutputConfig;
import software.amazon.awssdk.services.bedrockruntime.model.OutputFormat;
import software.amazon.awssdk.services.bedrockruntime.model.OutputFormatStructure;
import software.amazon.awssdk.services.bedrockruntime.model.OutputFormatType;
import software.amazon.awssdk.services.bedrockruntime.model.StopReason;
import software.amazon.awssdk.services.bedrockruntime.model.SystemContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ValidationException;
import software.amazon.awssdk.awscore.exception.AwsServiceException;

/**
 * Amazon Bedrock Converse with structured outputs. Authentication is the
 * Lambda IAM role (no API key, no vendor secret); the model is the Claude
 * Sonnet 5.5 global inference profile configured in Terraform, and the
 * account/region data-retention mode is pinned to {@code none} by the deploy
 * pipeline before the worker is enabled.
 *
 * <p>Nothing from the document or the model output is logged here.
 */
public class BedrockExtractor implements Extractor {

  private final BedrockRuntimeClient client;
  private final String modelId;

  public BedrockExtractor(String region, String modelId) {
    this(BedrockRuntimeClient.builder()
        .region(Region.of(region))
        .overrideConfiguration(ClientOverrideConfiguration.builder()
            // Lambda timeout is 150s; leave room to record the failure.
            .apiCallTimeout(Duration.ofSeconds(120))
            .apiCallAttemptTimeout(Duration.ofSeconds(115))
            .build())
        .build(), modelId);
  }

  BedrockExtractor(BedrockRuntimeClient client, String modelId) {
    this.client = client;
    this.modelId = modelId;
  }

  @Override
  public ModelOutput extract(List<ContentPreparer.PreparedContent> parts) {
    ConverseResponse response;
    try {
      response = client.converse(buildRequest(modelId, parts));
    } catch (ValidationException e) {
      // M17: permanent request rejection (bad/oversized content) will fail
      // identically on every redelivery; fail terminally now instead of
      // retrying for ~1h. Throttling/5xx stay retryable via propagation.
      throw new ExtractionFailure("extraction_rejected",
          "Não foi possível processar este documento. "
              + "Envie somente as páginas do exame ou uma foto mais nítida.");
    } catch (AwsServiceException e) {
      if (e.statusCode() == 403 || e.statusCode() == 404) {
        throw new ExtractionFailure("extraction_unavailable",
            "Não foi possível processar este documento no momento. "
                + "Tente enviar novamente mais tarde.");
      }
      throw e;
    }
    StopReason stopReason = response.stopReason();
    if (stopReason == StopReason.MAX_TOKENS
        || stopReason == StopReason.CONTENT_FILTERED
        || stopReason == StopReason.GUARDRAIL_INTERVENED) {
      throw ExtractionFailure.retryable("extraction_incomplete",
          "Não foi possível concluir a extração deste documento. "
              + "Envie somente as páginas do exame ou uma foto mais nítida.");
    }
    String json = null;
    if (response.output() != null && response.output().message() != null) {
      for (ContentBlock block : response.output().message().content()) {
        if (block.text() != null && !block.text().isBlank()) {
          json = block.text();
          break;
        }
      }
    }
    if (json == null) {
      throw ExtractionFailure.retryable("invalid_extraction_output",
          "Não foi possível extrair os dados deste documento. Tente enviar novamente.");
    }
    Integer inputTokens = response.usage() == null ? null : response.usage().inputTokens();
    Integer outputTokens = response.usage() == null ? null : response.usage().outputTokens();
    return new ModelOutput(json, inputTokens, outputTokens, modelId);
  }

  static ConverseRequest buildRequest(
      String modelId, List<ContentPreparer.PreparedContent> parts) {
    List<ContentBlock> content = new ArrayList<>();
    for (ContentPreparer.PreparedContent part : parts) {
      content.add(switch (part.kind()) {
        case DOCUMENT -> ContentBlock.fromDocument(DocumentBlock.builder()
            .format(DocumentFormat.PDF)
            // Neutral name only: the original filename is untrusted input.
            .name(part.name())
            .source(DocumentSource.fromBytes(SdkBytes.fromByteArray(part.bytes())))
            .build());
        case IMAGE -> ContentBlock.fromImage(ImageBlock.builder()
            .format(ImageFormat.fromValue(part.format()))
            .source(ImageSource.fromBytes(SdkBytes.fromByteArray(part.bytes())))
            .build());
      });
    }
    // A text block is required alongside document blocks.
    content.add(ContentBlock.fromText(ExtractionSchema.USER_TEXT));

    return ConverseRequest.builder()
        .modelId(modelId)
        .system(SystemContentBlock.fromText(ExtractionSchema.SYSTEM_PROMPT))
        .messages(Message.builder()
            .role(ConversationRole.USER)
            .content(content)
            .build())
        .inferenceConfig(InferenceConfiguration.builder()
            .maxTokens(8192)
            .temperature(0.0f)
            .build())
        .outputConfig(OutputConfig.builder()
            .textFormat(OutputFormat.builder()
                .type(OutputFormatType.JSON_SCHEMA)
                .structure(OutputFormatStructure.builder()
                    .jsonSchema(JsonSchemaDefinition.builder()
                        .name("document_extraction")
                        .description("Classify and extract a medical document")
                        .schema(ExtractionSchema.JSON_SCHEMA)
                        .build())
                    .build())
                .build())
            .build())
        .build();
  }
}
