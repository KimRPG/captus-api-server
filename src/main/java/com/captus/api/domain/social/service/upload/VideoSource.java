package com.captus.api.domain.social.service.upload;

// Random-access view of a finished video so publishers can stream and resume in chunks.
public interface VideoSource {
    long size();

    String contentType();

    byte[] read(long offset, int length);
}
