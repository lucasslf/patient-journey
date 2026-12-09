package br.com.oncotimeline.worker;

/**
 * An extraction failure with a safe pt-BR message (no document content, no
 * extracted values, no model output).
 *
 * <p>M17 classification: document-intrinsic failures (unsupported/corrupt/
 * oversized file, illegible scan, permanent provider rejection) are
 * terminal — retrying the same document will not help. Transient
 * model-output failures ({@link #retryable}) may succeed on a fresh model
 * call, so they redeliver until the receive cap instead of failing the
 * document immediately.
 */
public class ExtractionFailure extends RuntimeException {

  private final String code;
  private final boolean retryable;

  public ExtractionFailure(String code, String safeMessage) {
    this(code, safeMessage, false);
  }

  private ExtractionFailure(String code, String safeMessage, boolean retryable) {
    super(safeMessage);
    this.code = code;
    this.retryable = retryable;
  }

  /** Transient model-output failure: worth a fresh model call. */
  public static ExtractionFailure retryable(String code, String safeMessage) {
    return new ExtractionFailure(code, safeMessage, true);
  }

  public String code() {
    return code;
  }

  public boolean retryable() {
    return retryable;
  }
}
