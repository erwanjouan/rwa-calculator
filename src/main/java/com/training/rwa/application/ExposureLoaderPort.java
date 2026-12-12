package com.training.rwa.application;

import com.training.rwa.domain.Exposure;

import java.time.LocalDate;
import java.util.List;

public interface ExposureLoaderPort {
    List<Exposure> loadFor(LocalDate asOfDate);
}
