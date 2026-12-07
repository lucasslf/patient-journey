package br.com.oncotimeline.documents;

/**
 * A lab row that cannot be normalized (missing name/value, unparsable
 * number, duplicate parameter, inverted reference range). The message is
 * patient-facing pt-BR and carries no clinical values beyond what the
 * caller supplied. The API translates this to a 422; the worker treats it
 * as a terminal extraction failure.
 */
public class InvalidLabResultException extends IllegalArgumentException {

  public InvalidLabResultException(String message) {
    super(message);
  }
}
