package com.training.rwa.domain;

import java.io.Serializable;
import java.math.BigDecimal;
import java.math.RoundingMode;

// Basel III F-IRB formula — BCBS d424, Art. 153-154 CRR2
public class IrbaFoundationRwaCalculator implements Serializable {

    // PD floor per Basel III (Art. 160 CRR2)
    private static final double PD_FLOOR = 0.0003;

    public RwaResult compute(Exposure exposure, Facility facility,
                              BigDecimal ead, BigDecimal ccfPct, double pd) {
        double pdCapped = Math.max(pd, PD_FLOOR);
        double lgd      = facility.lgdType().lgdFraction();

        double riskWeightDecimal = switch (facility.exposureClass()) {
            case SOVEREIGN, BANK, CORPORATE -> computeNonRetail(pdCapped, lgd, effectiveMaturity(facility));
            case RETAIL                      -> computeRetail(pdCapped, lgd);
        };

        BigDecimal riskWeightPct = BigDecimal.valueOf(riskWeightDecimal * 100)
                .setScale(4, RoundingMode.HALF_UP);
        BigDecimal rwa = ead.multiply(BigDecimal.valueOf(riskWeightDecimal))
                .setScale(2, RoundingMode.HALF_UP);

        return new RwaResult(
                exposure.exposureId(),
                exposure.facilityId(),
                exposure.counterpartyId(),
                exposure.drawn(),
                exposure.undrawn(),
                ccfPct,
                ead,
                facility.exposureClass(),
                ApproachType.IRBA_FOUNDATION,
                null,
                BigDecimal.valueOf(pdCapped).setScale(6, RoundingMode.HALF_UP),
                BigDecimal.valueOf(lgd * 100).setScale(2, RoundingMode.HALF_UP),
                facility.maturityYears() != null
                        ? BigDecimal.valueOf(facility.maturityYears()).setScale(2, RoundingMode.HALF_UP)
                        : null,
                riskWeightPct,
                rwa
        );
    }

    // Basel III Art. 153: non-retail (sovereign, bank, corporate)
    private double computeNonRetail(double pd, double lgd, double m) {
        double r  = correlation(pd);
        double b  = maturityAdjustmentFactor(pd);
        double gPd  = NormalDistribution.inverseCdf(pd);
        double g999 = NormalDistribution.inverseCdf(0.999);

        double argument = Math.pow(1 - r, -0.5) * gPd
                        + Math.pow(r / (1 - r), 0.5) * g999;
        double k = Math.max(0.0,
                (lgd * NormalDistribution.cdf(argument) - pd * lgd)
                        * (1 + (m - 2.5) * b) / (1 - 1.5 * b));

        return k * 12.5;
    }

    // Basel III Art. 154: retail — different correlation, no maturity adjustment
    private double computeRetail(double pd, double lgd) {
        double r  = retailCorrelation(pd);
        double gPd  = NormalDistribution.inverseCdf(pd);
        double g999 = NormalDistribution.inverseCdf(0.999);

        double argument = Math.pow(1 - r, -0.5) * gPd
                        + Math.pow(r / (1 - r), 0.5) * g999;
        double k = Math.max(0.0, lgd * NormalDistribution.cdf(argument) - pd * lgd);

        return k * 12.5;
    }

    // Art. 153(1): asset value correlation for non-SME corporates / sovereigns / banks
    private double correlation(double pd) {
        double f = (1.0 - Math.exp(-50.0 * pd)) / (1.0 - Math.exp(-50.0));
        return 0.12 * f + 0.24 * (1.0 - f);
    }

    // Art. 154(1): retail asset value correlation
    private double retailCorrelation(double pd) {
        double f = (1.0 - Math.exp(-35.0 * pd)) / (1.0 - Math.exp(-35.0));
        return 0.03 * f + 0.16 * (1.0 - f);
    }

    // Art. 162: maturity adjustment factor b(PD)
    private double maturityAdjustmentFactor(double pd) {
        double term = 0.11852 - 0.05478 * Math.log(pd);
        return term * term;
    }

    // Art. 162: effective maturity M capped at [1, 5] years
    private double effectiveMaturity(Facility facility) {
        if (facility.maturityYears() == null) return 2.5;
        return Math.min(5.0, Math.max(1.0, facility.maturityYears()));
    }
}
