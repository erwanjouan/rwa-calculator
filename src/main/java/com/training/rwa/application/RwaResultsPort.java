package com.training.rwa.application;

import com.training.rwa.domain.RejectedExposure;
import com.training.rwa.domain.RwaResult;

import java.time.LocalDate;
import java.util.List;

public interface RwaResultsPort {
    void write(LocalDate asOfDate, List<RwaResult> computed, List<RejectedExposure> rejected);
}
