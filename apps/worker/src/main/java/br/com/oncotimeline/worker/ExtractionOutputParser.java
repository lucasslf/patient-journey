package br.com.oncotimeline.worker;

import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.LabResultInput;
import br.com.oncotimeline.documents.LabPlausibility;
import br.com.oncotimeline.documents.LabResultNormalizer;
import br.com.oncotimeline.documents.ObjectiveFieldPolicy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Validates the structured model output before anything is persisted.
 * Structured outputs make malformed JSON unlikely, not impossible to misuse:
 * category, dates, sizes, and lab rows are all re-checked here, lab rows go
 * through the shared normalizer (Segmentados -&gt; neutrophils, Brazilian
 * decimals, canonical units), and objective fields that name an
 * interpretation/conclusion are dropped so doctor-only content cannot leak
 * into patient-visible data even if the model misfiles it.
 */
public class ExtractionOutputParser {

  private static final ZoneId BRAZIL_ZONE = ZoneId.of("America/Sao_Paulo");
  private static final int MAX_LAB_RESULTS = 200;
  private static final int MAX_OBJECTIVE_FIELDS = 100;
  private static final int MAX_SHORT_TEXT = 500;
  private static final int MAX_LONG_TEXT = 20_000;

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final LabResultNormalizer normalizer = new LabResultNormalizer();

  public ParsedExtraction parse(String modelOutputJson) {
    JsonNode root;
    try {
      root = objectMapper.readTree(modelOutputJson);
    } catch (JsonProcessingException e) {
      throw invalidOutput();
    }
    if (root == null || !root.isObject()) {
      throw invalidOutput();
    }

    DocumentCategory category = category(root);
    LocalDate documentDate = date(root.get("documentDate"));
    String legibility = text(root.get("legibility"), 20);
    if (!Set.of("clear", "partial", "illegible").contains(legibility)) {
      throw invalidOutput();
    }

    JsonNode objective = root.get("objective");
    JsonNode doctorOnly = root.get("doctorOnly");
    if (objective == null || !objective.isObject()
        || doctorOnly == null || !doctorOnly.isObject()) {
      throw invalidOutput();
    }

    LabInputs labInputsResult = labInputs(root.get("labResults"));
    List<LabResultInput> labInputs = labInputsResult.inputs();
    ObjectNode objectiveData = objectiveData(objective);
    ObjectNode doctorOnlyData = doctorOnlyData(doctorOnly);

    if ("illegible".equals(legibility) && labInputs.isEmpty() && objectiveData.isEmpty()) {
      throw new ExtractionFailure("illegible_document",
          "Não foi possível ler este documento. Envie uma foto ou PDF mais nítido.");
    }

    // One bad/duplicate row must not kill the extraction or its alerts.
    var lenient = normalizer.normalizeAllLenient(labInputs, documentDate);
    List<LabResultNormalizer.NormalizedLabResult> labResults = lenient.results();
    boolean partial = lenient.partial() || labInputsResult.skippedRows() > 0;
    if (partial && labResults.isEmpty() && objectiveData.isEmpty()) {
      throw ExtractionFailure.retryable("invalid_lab_result",
          "Não foi possível ler os resultados laboratoriais deste documento.");
    }
    if (partial) {
      if ("clear".equals(legibility)) {
        legibility = "partial";
      }
    }
    // M7: partial/illegible must be visible, not only audit metadata.
    if (!"clear".equals(legibility)) {
      addObjectiveField(objectiveData,
          "illegible".equals(legibility) ? "Leitura difícil" : "Leitura parcial",
          "Parte deste documento pode não ter sido lida automaticamente; "
              + "confira o documento original.");
    }
    // M8: implausible/suspicious values flagged, never silently trusted.
    var flagged = labResults.stream().filter(LabPlausibility::needsReview)
        .map(r -> r.parameterName()).distinct().toList();
    if (!flagged.isEmpty()) {
      addObjectiveField(objectiveData, "Valor a conferir",
          "Valor possivelmente lido incorretamente (confira o original): "
              + String.join(", ", flagged) + ".");
    }

    return new ParsedExtraction(
        category, documentDate, writeJson(objectiveData), writeJson(doctorOnlyData),
        labResults, legibility);
  }

  private DocumentCategory category(JsonNode root) {
    String label = text(root.get("category"), 50);
    try {
      return DocumentCategory.fromLabel(label);
    } catch (IllegalArgumentException e) {
      throw invalidOutput();
    }
  }

  private record LabInputs(List<LabResultInput> inputs, int skippedRows) {
  }

  private LabInputs labInputs(JsonNode node) {
    if (node == null || !node.isArray() || node.size() > MAX_LAB_RESULTS) {
      throw invalidOutput();
    }
    List<LabResultInput> inputs = new ArrayList<>();
    int skipped = 0;
    for (JsonNode row : node) {
      try {
        if (!row.isObject()) {
          throw invalidOutput();
        }
        String parameterName = textOrNull(row.get("parameterName"), 200);
        if (parameterName == null) {
          skipped++;
          continue;
        }
        LocalDate resultDate;
        try {
          resultDate = date(row.get("resultDate"));
        } catch (ExtractionFailure e) {
          resultDate = null;
        }
        // parameterCode from the model is ignored by the normalizer, which
        // derives the code deterministically from the printed name.
        inputs.add(new LabResultInput(
            null,
            parameterName,
            textOrNull(row.get("value"), 100),
            textOrNull(row.get("valueText"), 200),
            textOrNull(row.get("unit"), 50),
            textOrNull(row.get("referenceLow"), 100),
            textOrNull(row.get("referenceHigh"), 100),
            textOrNull(row.get("referenceText"), 200),
            resultDate));
      } catch (ExtractionFailure e) {
        skipped++;
      }
    }
    return new LabInputs(inputs, skipped);
  }

  private void addObjectiveField(ObjectNode objectiveData, String name, String value) {
    ArrayNode fields = objectiveData.has("fields") && objectiveData.get("fields").isArray()
        ? (ArrayNode) objectiveData.get("fields") : objectMapper.createArrayNode();
    for (JsonNode field : fields) {
      if (name.equals(field.path("name").asText(null))) {
        return;
      }
    }
    ObjectNode entry = objectMapper.createObjectNode();
    entry.put("name", name);
    entry.put("value", value);
    fields.add(entry);
    objectiveData.set("fields", fields);
  }

  private ObjectNode objectiveData(JsonNode objective) {
    ObjectNode data = objectMapper.createObjectNode();
    putIfPresent(data, "examName", textOrNull(objective.get("examName"), MAX_SHORT_TEXT));
    putIfPresent(data, "facilityName",
        textOrNull(objective.get("facilityName"), MAX_SHORT_TEXT));
    LocalDate collectionDate = date(objective.get("collectionDate"));
    if (collectionDate != null) {
      data.put("collectionDate", collectionDate.toString());
    }
    JsonNode fields = objective.get("fields");
    if (fields == null || !fields.isArray() || fields.size() > MAX_OBJECTIVE_FIELDS) {
      throw invalidOutput();
    }
    ArrayNode kept = objectMapper.createArrayNode();
    for (JsonNode field : fields) {
      if (!field.isObject()) {
        throw invalidOutput();
      }
      String name = requiredText(field.get("name"), 200);
      String value = requiredText(field.get("value"), 2_000);
      if (ObjectiveFieldPolicy.isDoctorOnlyName(name)) {
        continue;
      }
      ObjectNode entry = objectMapper.createObjectNode();
      entry.put("name", name);
      entry.put("value", value);
      kept.add(entry);
    }
    if (!kept.isEmpty()) {
      data.set("fields", kept);
    }
    return data;
  }

  private ObjectNode doctorOnlyData(JsonNode doctorOnly) {
    ObjectNode data = objectMapper.createObjectNode();
    putIfPresent(data, "interpretation",
        textOrNull(doctorOnly.get("interpretation"), MAX_LONG_TEXT));
    putIfPresent(data, "conclusion",
        textOrNull(doctorOnly.get("conclusion"), MAX_LONG_TEXT));
    return data;
  }

  private LocalDate date(JsonNode node) {
    String value = textOrNull(node, 20);
    if (value == null) {
      return null;
    }
    LocalDate parsed;
    try {
      parsed = LocalDate.parse(value);
    } catch (DateTimeParseException e) {
      throw invalidOutput();
    }
    if (parsed.isAfter(LocalDate.now(BRAZIL_ZONE)) || parsed.getYear() < 1900) {
      // Implausible printed date: drop the date, keep the extraction.
      return null;
    }
    return parsed;
  }

  private String requiredText(JsonNode node, int maxLength) {
    String value = textOrNull(node, maxLength);
    if (value == null) {
      throw invalidOutput();
    }
    return value;
  }

  private String text(JsonNode node, int maxLength) {
    return requiredText(node, maxLength);
  }

  /** Trimmed text, or null for JSON null/blank; anything else is invalid. */
  private String textOrNull(JsonNode node, int maxLength) {
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isTextual() || node.asText().length() > maxLength) {
      throw invalidOutput();
    }
    String trimmed = node.asText().trim();
    return trimmed.isEmpty() ? null : trimmed;
  }

  private void putIfPresent(ObjectNode data, String field, String value) {
    if (value != null) {
      data.put(field, value);
    }
  }

  private String writeJson(ObjectNode node) {
    try {
      return objectMapper.writeValueAsString(node);
    } catch (JsonProcessingException e) {
      throw invalidOutput();
    }
  }


  private static ExtractionFailure invalidOutput() {
    return ExtractionFailure.retryable("invalid_extraction_output",
        "Não foi possível extrair os dados deste documento. Tente enviar novamente.");
  }
}
