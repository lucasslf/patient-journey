package br.com.oncotimeline.documents;

import java.util.UUID;

/** Testable boundary for the extraction queue. */
public interface ExtractionQueue {

  /** Sends exactly the document id as the message body. */
  void enqueue(UUID documentId);
}
