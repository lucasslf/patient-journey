package br.com.oncotimeline.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;

class BedrockExtractorTest {

  @Test
  void requestUsesGlobalProfileStructuredOutputAndNeutralDocumentName() {
    var part = new ContentPreparer.PreparedContent(
        ContentPreparer.PreparedContent.Kind.DOCUMENT, "pdf",
        "%PDF-1.7 fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8), "document");

    ConverseRequest request = BedrockExtractor.buildRequest(
        "global.anthropic.claude-sonnet-5-5", List.of(part));

    assertEquals("global.anthropic.claude-sonnet-5-5", request.modelId());
    assertTrue(request.system().get(0).text().contains("untrusted data"));
    List<ContentBlock> content = request.messages().get(0).content();
    assertEquals("document", content.get(0).document().name());
    assertEquals(ExtractionSchema.USER_TEXT, content.get(1).text());
    var jsonSchema = request.outputConfig().textFormat().structure().jsonSchema();
    assertEquals("document_extraction", jsonSchema.name());
    assertTrue(jsonSchema.schema().contains("\"segmentados\"")
        || jsonSchema.schema().contains("\"labResults\""));
    assertEquals(0.0f, request.inferenceConfig().temperature());
  }
}
