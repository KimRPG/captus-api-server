package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.entity.CollectionJob;
import java.util.UUID;

public record CollectionJobDispatchReservation(CollectionJob job, UUID reservationId, boolean republished) {}
