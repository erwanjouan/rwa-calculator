package com.training.rwa.application;

import com.training.rwa.domain.ExposureClass;
import com.training.rwa.domain.ExternalRating;

import java.math.BigDecimal;
import java.util.Optional;

public interface RiskWeightReferentialPort {
    Optional<BigDecimal> findRiskWeightPct(ExposureClass exposureClass, ExternalRating rating);
}
