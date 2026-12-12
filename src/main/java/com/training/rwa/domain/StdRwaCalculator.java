package com.training.rwa.domain;

import java.io.Serializable;
import java.math.BigDecimal;
import java.math.RoundingMode;

public class StdRwaCalculator implements Serializable {

    public RwaResult compute(Exposure exposure, Facility facility,
                              BigDecimal ead, BigDecimal ccfPct,
                              ExternalRating rating, BigDecimal riskWeightPct) {
        BigDecimal rwa = ead.multiply(riskWeightPct)
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);

        return new RwaResult(
                exposure.exposureId(),
                exposure.facilityId(),
                exposure.counterpartyId(),
                exposure.drawn(),
                exposure.undrawn(),
                ccfPct,
                ead,
                facility.exposureClass(),
                ApproachType.STD,
                rating,
                null, null, null,
                riskWeightPct,
                rwa
        );
    }
}
