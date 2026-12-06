package com.captus.api.global.objectstorage;

public record StoredObject(String bucket, String key, long sizeBytes) {}
