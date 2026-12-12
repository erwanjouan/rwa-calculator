package com.training.rwa.application;

import com.training.rwa.domain.FacilityType;

import java.math.BigDecimal;
import java.util.Optional;

public interface CcfReferentialPort {
    Optional<BigDecimal> findCcfPct(FacilityType facilityType);
}
