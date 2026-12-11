package br.com.oncotimeline.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Gemini Flash via the direct Generative Language API (pilot provider,
 * 2026-12-11: Bedrock account quota is zero and the pilot needs the cheapest
 * adequate model, not SOTA). One structured classify-and-extract call with
 * the same prompt/schema as {@link BedrockExtractor}; the API key comes from
 * Secrets Manager (see ExtractionHandler), never from code or the repo.
 *
 * <p>Free-tier caveat: Google may use free-tier content to improve its
 * products, so until the project is on the paid tier only synthetic or the
 * team's own test documents may be sent. See docs/decisions.md.
 *
 * <p>Nothing from the document, the key, or the model output is logged here.
 */
public class GeminiExtractor implements Extractor {

  /** Transport seam for tests: sends the JSON body, returns status + body. */
  interface Transport {
    Response send(URI uri, String apiKey, String jsonBody) throws IOException, InterruptedException;
  }

  record Response(int status, String body) {
  }

  private static final String DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com";

  private final Transport transport;
  private final String baseUrl;
  private final String modelId;
  private final String apiKey;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public GeminiExtractor(String modelId, String apiKey) {
    this(modelId, apiKey, DEFAULT_BASE_URL, httpTransport());
  }

  GeminiExtractor(String modelId, String apiKey, String baseUrl, Transport transport) {
    this.modelId = modelId;
    this.apiKey = apiKey;
    this.baseUrl = baseUrl;
    this.transport = transport;
  }

  private static Transport httpTransport() {
    HttpClient client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(15))
        .build();
    return (uri, key, body) -> {
      HttpRequest request = HttpRequest.newBuilder(uri)
          .timeout(Duration.ofSeconds(115))
          .header("Content-Type", "application/json")
          .header("x-goog-api-key", key)
          .POST(HttpRequest.BodyPublishers.ofString(body))
          .build();
      HttpResponse<String> response =
          client.send(request, HttpResponse.BodyHandlers.ofString());
      return new Response(response.statusCode(), response.body());
    };
  }

  @Override
  public ModelOutput extract(List<ContentPreparer.PreparedContent> parts) {
    String requestBody;
    try {
      requestBody = objectMapper.writeValueAsString(buildRequest(parts));
    } catch (IOException e) {
      throw new IllegalStateException("Could not build Gemini request", e);
    }
    URI uri = URI.create(baseUrl + "/v1beta/models/" + modelId + ":generateContent");
    Response response;
    try {
      response = transport.send(uri, apiKey, requestBody);
    } catch (IOException e) {
      // Transient network failure: let SQS redeliver.
      throw new IllegalStateException("Gemini request failed", e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Gemini request interrupted", e);
    }
    if (response.status() == 400) {
      // Permanent request rejection will fail identically on redelivery.
      throw new ExtractionFailure("extraction_rejected",
          "Não foi possível processar este documento. "
              + "Envie somente as páginas do exame ou uma foto mais nítida.");
    }
    if (response.status() == 401 || response.status() == 403 || response.status() == 404) {
      throw new ExtractionFailure("extraction_unavailable",
          "Não foi possível processar este documento no momento. "
              + "Tente enviar novamente mais tarde.");
    }
    if (response.status() != 200) {
      // 429/5xx and anything unexpected: retryable via SQS redelivery.
      throw new IllegalStateException("Gemini returned HTTP " + response.status());
    }
    return parseResponse(response.body());
  }

  ObjectNode buildRequest(List<ContentPreparer.PreparedContent> parts) throws IOException {
    ObjectNode root = objectMapper.createObjectNode();
    ObjectNode system = root.putObject("systemInstruction");
    system.putArray("parts").addObject().put("text", ExtractionSchema.SYSTEM_PROMPT);

    ArrayNode contents = root.putArray("contents");
    ObjectNode turn = contents.addObject();
    turn.put("role", "user");
    ArrayNode partNodes = turn.putArray("parts");
    for (ContentPreparer.PreparedContent part : parts) {
      ObjectNode inline = partNodes.addObject().putObject("inlineData");
      inline.put("mimeType", mimeType(part));
      inline.put("data", Base64.getEncoder().encodeToString(part.bytes()));
    }
    partNodes.addObject().put("text", ExtractionSchema.USER_TEXT);

    ObjectNode generation = root.putObject("generationConfig");
    generation.put("temperature", 0);
    generation.put("maxOutputTokens", 8192);
    generation.put("responseMimeType", "application/json");
    generation.set("responseJsonSchema", geminiSchema());
    return root;
  }

  private static String mimeType(ContentPreparer.PreparedContent part) {
    return switch (part.kind()) {
      case DOCUMENT -> "application/pdf";
      case IMAGE -> "image/" + part.format();
    };
  }

  /**
   * The shared JSON Schema minus keywords Gemini's structured output does not
   * accept ({@code additionalProperties}, {@code format}); the parser still
   * validates everything before persistence.
   */
  JsonNode geminiSchema() throws IOException {
    JsonNode schema = objectMapper.readTree(ExtractionSchema.JSON_SCHEMA);
    stripUnsupported(schema);
    return schema;
  }

  private static void stripUnsupported(JsonNode node) {
    if (node.isObject()) {
      ObjectNode object = (ObjectNode) node;
      object.remove("additionalProperties");
      object.remove("format");
      Iterator<Map.Entry<String, JsonNode>> fields = object.fields();
      while (fields.hasNext()) {
        stripUnsupported(fields.next().getValue());
      }
    } else if (node.isArray()) {
      node.forEach(GeminiExtractor::stripUnsupported);
    }
  }

  ModelOutput parseResponse(String body) {
    JsonNode root;
    try {
      root = objectMapper.readTree(body);
    } catch (IOException e) {
      throw invalidOutput();
    }
    JsonNode candidates = root.path("candidates");
    if (!candidates.isArray() || candidates.isEmpty()) {
      // Blocked prompt / no candidate: retryable, same as Bedrock guardrail.
      throw ExtractionFailure.retryable("extraction_incomplete",
          "Não foi possível concluir a extração deste documento. "
              + "Envie somente as páginas do exame ou uma foto mais nítida.");
    }
    JsonNode candidate = candidates.get(0);
    String finishReason = candidate.path("finishReason").asText("");
    if ("MAX_TOKENS".equals(finishReason) || "SAFETY".equals(finishReason)
        || "RECITATION".equals(finishReason) || "BLOCKLIST".equals(finishReason)
        || "PROHIBITED_CONTENT".equals(finishReason)) {
      throw ExtractionFailure.retryable("extraction_incomplete",
          "Não foi possível concluir a extração deste documento. "
              + "Envie somente as páginas do exame ou uma foto mais nítida.");
    }
    String json = null;
    for (JsonNode part : candidate.path("content").path("parts")) {
      String text = part.path("text").asText(null);
      if (text != null && !text.isBlank() && !part.path("thought").asBoolean(false)) {
        json = text;
        break;
      }
    }
    if (json == null) {
      throw invalidOutput();
    }
    JsonNode usage = root.path("usageMetadata");
    Integer inputTokens = usage.hasNonNull("promptTokenCount")
        ? usage.get("promptTokenCount").asInt() : null;
    Integer outputTokens = usage.hasNonNull("candidatesTokenCount")
        ? usage.get("candidatesTokenCount").asInt() : null;
    return new ModelOutput(json, inputTokens, outputTokens, modelId);
  }

  private static ExtractionFailure invalidOutput() {
    return ExtractionFailure.retryable("invalid_extraction_output",
        "Não foi possível extrair os dados deste documento. Tente enviar novamente.");
  }
}
