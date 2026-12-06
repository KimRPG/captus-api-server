package com.captus.api.domain.collection.service;

/** Size limits shared by stored, saved, and rendered clip edit documents. */
public final class ClipEditDocumentLimits {

    /** Serialized JSON size limit for an edit document or render request document (4 MiB). */
    public static final int MAX_DOCUMENT_BYTES = 4_194_304;

    private ClipEditDocumentLimits() {
    }
}
