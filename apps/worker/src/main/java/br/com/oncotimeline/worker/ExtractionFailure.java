package br.com.oncotimeline.worker;

/**
 * A document-intrinsic extraction failure: retrying the same document will
 * not help (unsupported/corrupt/oversized file, illegible scan, invalid
 * model output). The worker records the document as FAILED with this
 * message and deletes the SQS message instead of looping to the DLQ.
 *
 * <p>The message is safe to store and show: pt-BR, no document content, no
 * extracted values, no model output.
 */
public class ExtractionFailure extends RuntimeException {

  private final String code;

  public ExtractionFailure(String code, String safeMessage) {
    super(safeMessage);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
