package com.training.rwa.infrastructure.spark;

import com.training.rwa.domain.*;
import org.apache.spark.broadcast.Broadcast;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Map;

/**
 * Serializable processor executed on each Spark executor.
 *
 * <p>Holds broadcast references (not the data themselves — Spark serialises only the
 * broadcast ID; each executor reconstructs the value from its local cache) and the
 * two stateless domain calculators.
 *
 * <p>This class mirrors the orchestration logic in {@link com.training.rwa.application.ComputeRwa}
 * but in a form that Spark can serialise and distribute across executors.
 * The domain calculators ({@link StdRwaCalculator}, {@link IrbaFoundationRwaCalculator})
 * carry no instance state so they are cheaply serialised as part of the closure.
 */
class SparkRwaProcessor implements Serializable {

    @Serial private static final long serialVersionUID = 1L;

    private static final Logger log = LoggerFactory.getLogger(SparkRwaProcessor.class);

    // Broadcast variables: only the ID is serialised; the Map value is in the executor cache.
    private final Broadcast<Map<FacilityType, BigDecimal>>   ccfBroadcast;
    private final Broadcast<Map<String, ExternalRating>>     stdNotationBroadcast;
    private final Broadcast<Map<String, Double>>             irbNotationBroadcast;
    private final Broadcast<Map<String, BigDecimal>>         riskWeightBroadcast;
    private final Broadcast<Map<String, Facility>>           facilityBroadcast;

    private final StdRwaCalculator            stdCalc  = new StdRwaCalculator();
    private final IrbaFoundationRwaCalculator irbaCalc = new IrbaFoundationRwaCalculator();

    SparkRwaProcessor(Broadcast<Map<FacilityType, BigDecimal>>   ccfBroadcast,
                      Broadcast<Map<String, ExternalRating>>     stdNotationBroadcast,
                      Broadcast<Map<String, Double>>             irbNotationBroadcast,
                      Broadcast<Map<String, BigDecimal>>         riskWeightBroadcast,
                      Broadcast<Map<String, Facility>>           facilityBroadcast) {
        this.ccfBroadcast          = ccfBroadcast;
        this.stdNotationBroadcast  = stdNotationBroadcast;
        this.irbNotationBroadcast  = irbNotationBroadcast;
        this.riskWeightBroadcast   = riskWeightBroadcast;
        this.facilityBroadcast     = facilityBroadcast;
    }

    ProcessingResult process(Exposure exposure, LocalDate asOfDate) {
        Facility facility = facilityBroadcast.value().get(exposure.facilityId());
        if (facility == null) {
            return ProcessingResult.rejected(new RejectedExposure(
                    exposure.exposureId(), exposure.facilityId(), exposure.counterpartyId(),
                    "Facility " + exposure.facilityId() + " not found"));
        }

        BigDecimal ccfPct = ccfBroadcast.value()
                .getOrDefault(facility.facilityType(), BigDecimal.ZERO);
        BigDecimal ead = computeEad(exposure.drawn(), exposure.undrawn(), ccfPct);

        return switch (facility.approachType()) {
            case STD             -> std(exposure, facility, ead, ccfPct, asOfDate);
            case IRBA_FOUNDATION -> irba(exposure, facility, ead, ccfPct, asOfDate);
        };
    }

    private ProcessingResult std(Exposure exposure, Facility facility,
                                  BigDecimal ead, BigDecimal ccfPct, LocalDate asOfDate) {
        ExternalRating rating = stdNotationBroadcast.value()
                .getOrDefault(exposure.counterpartyId(), ExternalRating.UNRATED);

        String rwKey = facility.exposureClass().name() + "_" + rating.name();
        BigDecimal riskWeightPct = riskWeightBroadcast.value().get(rwKey);
        if (riskWeightPct == null) {
            return ProcessingResult.rejected(new RejectedExposure(
                    exposure.exposureId(), exposure.facilityId(), exposure.counterpartyId(),
                    "No risk weight for (" + facility.exposureClass() + ", " + rating + ")"));
        }

        return ProcessingResult.computed(
                stdCalc.compute(exposure, facility, ead, ccfPct, rating, riskWeightPct));
    }

    private ProcessingResult irba(Exposure exposure, Facility facility,
                                   BigDecimal ead, BigDecimal ccfPct, LocalDate asOfDate) {
        Double pd = irbNotationBroadcast.value().get(exposure.counterpartyId());
        if (pd == null) {
            return ProcessingResult.rejected(new RejectedExposure(
                    exposure.exposureId(), exposure.facilityId(), exposure.counterpartyId(),
                    "No internal PD for counterparty " + exposure.counterpartyId() + " on " + asOfDate));
        }
        return ProcessingResult.computed(
                irbaCalc.compute(exposure, facility, ead, ccfPct, pd));
    }

    private static BigDecimal computeEad(BigDecimal drawn, BigDecimal undrawn, BigDecimal ccfPct) {
        return drawn.add(undrawn.multiply(ccfPct)
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP));
    }
}
