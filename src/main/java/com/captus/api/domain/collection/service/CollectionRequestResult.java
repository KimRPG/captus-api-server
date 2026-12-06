package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.entity.CollectionJob;

public record CollectionRequestResult(CollectionJob job, boolean reused) {}
