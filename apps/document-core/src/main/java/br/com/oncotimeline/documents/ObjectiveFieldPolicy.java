package br.com.oncotimeline.documents;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;

/**
 * Patient-blindness guard for free-form objective field names/keys.
 *
 * <p>Extraction and correction payloads carry free-form {@code fields}
 * ({@code name}/{@code value}) plus preserved unknown keys. Exact-name
 * blocklists missed synonyms such as "Impressão diagnóstica", letting
 * doctor-only interpretation reach patient payloads, UI, and LGPD export.
 * This policy matches accent/case-insensitively on whole tokens (and on the
 * squashed form for camelCase keys like {@code doctorComment}), so synonym
 * names are caught wherever objective data is accepted or emitted.
 */
public final class ObjectiveFieldPolicy {

  private static final Set<String> DOCTOR_ONLY_TOKENS = Set.of(
      "conclusion", "conclusao", "conclusoes",
      "interpretation", "interpretacao", "interpretacoes",
      "impressao", "impressoes",
      "diagnostico", "diagnostica", "diagnosticos", "diagnosticas",
      "conduta", "condutas",
      "parecer", "pareceres",
      "recomendacao", "recomendacoes", "recommendation", "recommendations",
      "insight", "insights",
      "alert", "alerts", "alerta", "alertas",
      "report", "relatorio", "relatorios",
      "hipotese", "hipoteses");

  private static final Set<String> DOCTOR_ONLY_SQUASHED = Set.of(
      "doctorcomment", "comentariomedico", "comentariosmedicos",
      "doctoronly", "doctoronlydata", "relevant", "doctorrelevant",
      "includeinreport", "avaliacaomedica", "observacaomedica",
      "observacoesmedicas", "juizoclinico", "analiseclinica",
      "orientacaomedica", "orientacoesmedicas");

  private ObjectiveFieldPolicy() {
  }

  /** True when a field name or JSON key names doctor-only content. */
  public static boolean isDoctorOnlyName(String name) {
    if (name == null || name.isBlank()) {
      return false;
    }
    String normalized = Normalizer.normalize(name, Normalizer.Form.NFD)
        .replaceAll("\\p{M}", "")
        .toLowerCase(Locale.ROOT);
    String squashed = normalized.replaceAll("[^a-z]", "");
    if (DOCTOR_ONLY_SQUASHED.contains(squashed)) {
      return true;
    }
    for (String token : normalized.split("[^a-z]+")) {
      if (DOCTOR_ONLY_TOKENS.contains(token)) {
        return true;
      }
    }
    return false;
  }
}
