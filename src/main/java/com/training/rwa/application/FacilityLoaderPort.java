package com.training.rwa.application;

import com.training.rwa.domain.Facility;

import java.util.Map;

public interface FacilityLoaderPort {
    Map<String, Facility> loadAll();
}
