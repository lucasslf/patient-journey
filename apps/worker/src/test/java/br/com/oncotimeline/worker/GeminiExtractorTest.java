package br.com.oncotimeline.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class GeminiExtractorTest {

  private static final List<ContentPreparer.PreparedContent> PARTS = List.of(
      new ContentPreparer.PreparedContent(
          ContentPreparer.PreparedContent.Kind.DOCUMENT, "pdf",
          "%PDF-fake".getBytes(StandardCharsets.UTF_8), "document-1"),
      new ContentPreparer.PreparedContent(
          ContentPreparer.PreparedContent.Kind.IMAGE, "png",
          new byte[] {1, 2, 3}, "image-1"));

  private GeminiExtractor extractor(GeminiExtractor.Transport transport) {
    return new GeminiExtractor("gemini-3.8-flash", "test-key",
        "https://generativelanguage.googleapis.com", transport);
  }

  @Test
  void sendsInlinePartsSchemaAndKeyHeaderAndParsesUsage() throws Exception {
    AtomicReference<String> uri = new AtomicReference<>();
    AtomicReference<String> key = new AtomicReference<>();
    AtomicReference<String> body = new AtomicReference<>();
    GeminiExtractor extractor = extractor((u, k, b) -> {
      uri.set(u.toString());
      key.set(k);
      body.set(b);
      return new GeminiExtractor.Response(200, """
          {"candidates":[{"finishReason":"STOP","content":{"parts":[
            {"text":"{\\"category\\":\\"laboratory\\"}"}]}}],
           "usageMetadata":{"promptTokenCount":123,"candidatesTokenCount":45}}
          """);
    });

    Extractor.ModelOutput output = extractor.extract(PARTS);

    assertEquals("{\"category\":\"laboratory\"}", output.json());
    assertEquals(123, output.inputTokens());
    assertEquals(45, output.outputTokens());
    assertEquals("gemini-3.8-flash", output.modelId());
    assertTrue(uri.get().endsWith("/v1beta/models/gemini-3.8-flash:generateContent"));
    assertEquals("test-key", key.get());
    assertFalse(uri.get().contains("test-key"));

    JsonNode request = new ObjectMapper().readTree(body.get());
    assertEquals(ExtractionSchema.SYSTEM_PROMPT,
        request.path("systemInstruction").path("parts").get(0).path("text").asText());
    JsonNode parts = request.path("contents").get(0).path("parts");
    assertEquals("application/pdf", parts.get(0).path("inlineData").path("mimeType").asText());
    assertEquals("image/png", parts.get(1).path("inlineData").path("mimeType").asText());
    assertEquals(ExtractionSchema.USER_TEXT, parts.get(2).path("text").asText());
    JsonNode generation = request.path("generationConfig");
    assertEquals("application/json", generation.path("responseMimeType").asText());
    JsonNode schema = generation.path("responseJsonSchema");
    assertEquals("object", schema.path("type").asText());
    assertFalse(schema.has("additionalProperties"));
    assertFalse(schema.path("properties").path("documentDate")
        .path("anyOf").get(0).has("format"));
  }

  @Test
  void badRequestIsTerminalAndAuthFailureIsUnavailable() {
    ExtractionFailure rejected = assertThrows(ExtractionFailure.class,
        () -> extractor((u, k, b) -> new GeminiExtractor.Response(400, "{}"))
            .extract(PARTS));
    assertEquals("extraction_rejected", rejected.code());

    ExtractionFailure unavailable = assertThrows(ExtractionFailure.class,
        () -> extractor((u, k, b) -> new GeminiExtractor.Response(403, "{}"))
            .extract(PARTS));
    assertEquals("extraction_unavailable", unavailable.code());
  }

  @Test
  void throttlingAndServerErrorsStayRetryable() {
    assertThrows(IllegalStateException.class,
        () -> extractor((u, k, b) -> new GeminiExtractor.Response(429, "{}"))
            .extract(PARTS));
    assertThrows(IllegalStateException.class,
        () -> extractor((u, k, b) -> new GeminiExtractor.Response(500, "{}"))
            .extract(PARTS));
  }

  @Test
  void blockedOrTruncatedOutputIsRetryableIncomplete() {
    ExtractionFailure blocked = assertThrows(ExtractionFailure.class,
        () -> extractor((u, k, b) -> new GeminiExtractor.Response(200,
            "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}")).extract(PARTS));
    assertEquals("extraction_incomplete", blocked.code());
    assertTrue(blocked.retryable());

    ExtractionFailure truncated = assertThrows(ExtractionFailure.class,
        () -> extractor((u, k, b) -> new GeminiExtractor.Response(200,
            "{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\",\"content\":"
                + "{\"parts\":[{\"text\":\"{}\"}]}}]}")).extract(PARTS));
    assertEquals("extraction_incomplete", truncated.code());
  }
}
