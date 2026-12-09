package br.com.oncotimeline.documents;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ObjectiveFieldPolicyTest {

  @Test
  void catchesSynonymDoctorOnlyNamesAccentAndCaseInsensitively() {
    for (String name : new String[] {
        "Impressão diagnóstica", "IMPRESSAO CLINICA", "Conclusão do laudo",
        "Interpretação", "Conduta sugerida", "Parecer médico",
        "Recomendações", "Hipótese diagnóstica", "doctorComment",
        "comentário médico", "includeInReport", "Alerta crítico",
        "Relatório", "conclusion", "insight"}) {
      assertTrue(ObjectiveFieldPolicy.isDoctorOnlyName(name), name);
    }
  }

  @Test
  void keepsObjectiveNames() {
    for (String name : new String[] {
        "Material", "Método", "examName", "facilityName", "collectionDate",
        "futureField", "Leitura parcial", "Valor de referência", "fields",
        "name", "value"}) {
      assertFalse(ObjectiveFieldPolicy.isDoctorOnlyName(name), name);
    }
  }
}
