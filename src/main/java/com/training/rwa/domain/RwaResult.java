package com.training.rwa.domain;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

public record RwaResult(
        String exposureId,
        String facilityId,
        String counterpartyId,
        BigDecimal drawn,
        BigDecimal undrawn,
        BigDecimal ccfPct,
        BigDecimal ead,
        ExposureClass exposureClass,
        ApproachType approachType,
        // STD only (null for IRBA)
        ExternalRating externalRating,
        // IRBA only (null for STD)
        BigDecimal pd,
        BigDecimal lgdPct,
        BigDecimal maturityYears,
        // Both approaches
        BigDecimal riskWeightPct,
        BigDecimal rwa
) implements Serializable {
    @Serial private static final long serialVersionUID = 1L;
}
