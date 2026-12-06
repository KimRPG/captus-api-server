package com.captus.api.global.objectstorage;

import java.nio.file.Path;

public interface ObjectStorageClient {

    StoredObject putIfAbsent(String key, Path file);

    void download(String bucket, String key, Path destination);

    byte[] read(String bucket, String key);
}
