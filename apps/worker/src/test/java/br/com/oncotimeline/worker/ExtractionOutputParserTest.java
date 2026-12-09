package br.com.oncotimeline.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.oncotimeline.documents.DocumentCategory;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** Fixture laudo (hemograma) as the structured model output would carry it. */
class ExtractionOutputParserTest {

  private final ExtractionOutputParser parser = new ExtractionOutputParser();

  private static final String HEMOGRAMA = """
      {
        "category": "laboratory",
        "documentDate": "2026-04-18",
        "legibility": "clear",
        "objective": {
          "examName": "Hemograma com Contagem de Plaquetas",
          "facilityName": "Laboratório Exemplo",
          "collectionDate": "2026-04-18",
          "fields": [
            {"name": "Material", "value": "Sangue total"},
            {"name": "Conclusão", "value": "texto que não pode vazar para o paciente"},
            {"name": "Impressão diagnóstica", "value": "sinonimo que nao pode vazar"},
            {"name": "Conduta sugerida", "value": "conduta que nao pode vazar"}
          ]
        },
        "labResults": [
          {"parameterCode": null, "parameterName": "Segmentados", "value": "850",
           "valueText": null, "unit": "/mm3", "referenceLow": "1.800",
           "referenceHigh": "7.800", "referenceText": "1.800 a 7.800 /mm3",
           "resultDate": null},
          {"parameterCode": null, "parameterName": "Segmentados", "value": "55,0",
           "valueText": null, "unit": "%", "referenceLow": "40,0",
           "referenceHigh": "75,0", "referenceText": null, "resultDate": null},
          {"parameterCode": null, "parameterName": "Hemoglobina", "value": "6,8",
           "valueText": null, "unit": "g/dL", "referenceLow": "12,0",
           "referenceHigh": "15,5", "referenceText": null, "resultDate": null},
          {"parameterCode": null, "parameterName": "Plaquetas", "value": "19.500",
           "valueText": null, "unit": "/mm3", "referenceLow": "150.000",
           "referenceHigh": "400.000", "referenceText": null, "resultDate": null}
        ],
        "doctorOnly": {
          "interpretation": "Interpretação impressa no laudo.",
          "conclusion": "Conclusão impressa no laudo."
        }
      }
      """;

  @Test
  void futureDocumentDateIsDroppedNotTerminal() {
    ParsedExtraction extraction = parser.parse(
        HEMOGRAMA.replace("2026-04-18", "2099-04-18"));
    assertNull(extraction.documentDate());
    assertEquals(4, extraction.labResults().size());
  }

  @Test
  void mapsSegmentadosToNeutrophilsAndNormalizesBrazilianValues() {
    ParsedExtraction extraction = parser.parse(HEMOGRAMA);

    assertEquals(DocumentCategory.LABORATORY, extraction.category());
    assertEquals(4, extraction.labResults().size());

    var neutrophils = extraction.labResults().get(0);
    assertEquals("neutrophils", neutrophils.parameterCode());
    assertEquals(new BigDecimal("850"), neutrophils.valueNumeric());
    assertEquals("/µL", neutrophils.unit());
    assertEquals(new BigDecimal("1800"), neutrophils.referenceLow());

    var neutrophilsPercent = extraction.labResults().get(1);
    assertEquals("neutrophils_percent", neutrophilsPercent.parameterCode());
    assertEquals(new BigDecimal("55"), neutrophilsPercent.valueNumeric());

    assertEquals("hemoglobin", extraction.labResults().get(2).parameterCode());
    assertEquals(new BigDecimal("6.8"), extraction.labResults().get(2).valueNumeric());
    assertEquals("platelets", extraction.labResults().get(3).parameterCode());
    assertEquals(new BigDecimal("19500"), extraction.labResults().get(3).valueNumeric());
  }

  @Test
  void keepsInterpretationOutOfPatientVisibleObjectiveData() {
    ParsedExtraction extraction = parser.parse(HEMOGRAMA);

    assertFalse(extraction.objectiveDataJson().contains("Conclusão"));
    assertFalse(extraction.objectiveDataJson().contains("vazar"));
    assertFalse(extraction.objectiveDataJson().contains("Impressão diagnóstica"));
    assertFalse(extraction.objectiveDataJson().contains("Conduta"));
    assertFalse(extraction.objectiveDataJson().contains("Interpretação impressa"));
    assertTrue(extraction.doctorOnlyDataJson().contains("Conclusão impressa no laudo."));
    assertTrue(extraction.objectiveDataJson().contains("Hemograma"));
  }

  @Test
  void rejectsCategoryOutsideTheFive() {
    String json = HEMOGRAMA.replace("\"laboratory\"", "\"billing\"");
    ExtractionFailure failure =
        assertThrows(ExtractionFailure.class, () -> parser.parse(json));
    assertEquals("invalid_extraction_output", failure.code());
  }

  @Test
  void rejectsFutureDocumentDateAndGarbage() {
    String future = HEMOGRAMA.replace("2026-04-18", "2999-01-01");
    assertThrows(ExtractionFailure.class, () -> parser.parse(future));
    assertThrows(ExtractionFailure.class, () -> parser.parse("not json"));
    assertThrows(ExtractionFailure.class, () -> parser.parse("{}"));
  }

  @Test
  void illegibleDocumentFailsTerminallyWithClearMessage() {
    String json = """
        {"category": "laboratory", "documentDate": null, "legibility": "illegible",
         "objective": {"examName": null, "facilityName": null, "collectionDate": null,
                       "fields": []},
         "labResults": [],
         "doctorOnly": {"interpretation": null, "conclusion": null}}
        """;
    ExtractionFailure failure =
        assertThrows(ExtractionFailure.class, () -> parser.parse(json));
    assertEquals("illegible_document", failure.code());
  }

  @Test
  void duplicateAndBadRowsKeepExtractionPartialNotFailed() {
    String json = HEMOGRAMA
        .replace("{\"parameterCode\": null, \"parameterName\": \"Plaquetas\"",
            "{\"parameterCode\": \"neutrophils_percent\", \"parameterName\": \"Neutrófilos\","
                + " \"value\": \"850\", \"valueText\": null, \"unit\": \"/mm3\","
                + " \"referenceLow\": null, \"referenceHigh\": null,"
                + " \"referenceText\": null, \"resultDate\": null},"
                + " {\"parameterCode\": null, \"parameterName\": \"Leucócitos\","
                + " \"value\": \"800-900\", \"valueText\": null, \"unit\": \"/mm3\","
                + " \"referenceLow\": null, \"referenceHigh\": null,"
                + " \"referenceText\": null, \"resultDate\": null},"
                + " {\"parameterCode\": null, \"parameterName\": \"Plaquetas\"");
    ParsedExtraction extraction = parser.parse(json);
    assertEquals("partial", extraction.legibility());
    assertTrue(extraction.objectiveDataJson().contains("Leitura parcial"));
    assertEquals(1, extraction.labResults().stream()
        .filter(r -> r.parameterCode().equals("neutrophils")).count());
    assertTrue(extraction.labResults().stream()
        .anyMatch(r -> r.parameterCode().equals("platelets")));
  }

  @Test
  void partialLegibilityAndImplausibleValueAreVisibleInObjectiveData() {
    String json = HEMOGRAMA
        .replace("\"legibility\": \"clear\"", "\"legibility\": \"partial\"")
        .replace("\"value\": \"850\"", "\"value\": \"0\"");
    ParsedExtraction extraction = parser.parse(json);
    assertTrue(extraction.objectiveDataJson().contains("Leitura parcial"));
    assertTrue(extraction.objectiveDataJson().contains("Valor a conferir"));
  }
}
