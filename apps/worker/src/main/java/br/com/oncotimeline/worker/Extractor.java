package br.com.oncotimeline.worker;

import java.util.List;

/**
 * The model port: one structured classify-and-extract call per document.
 * Implementations throw {@link ExtractionFailure} for document-intrinsic
 * problems and any other RuntimeException for retryable failures (throttling,
 * transient service errors, misconfiguration), which SQS redelivers.
 */
public interface Extractor {

  record ModelOutput(String json, Integer inputTokens, Integer outputTokens, String modelId) {
  }

  ModelOutput extract(List<ContentPreparer.PreparedContent> parts);
}
