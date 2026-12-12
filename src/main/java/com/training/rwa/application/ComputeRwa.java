package com.training.rwa.application;

import com.training.rwa.domain.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class ComputeRwa {

    private static final Logger log = LoggerFactory.getLogger(ComputeRwa.class);

    private final ExposureLoaderPort            exposureLoader;
    private final FacilityLoaderPort            facilityLoader;
    private final CcfReferentialPort            ccfReferential;
    private final StdNotationReferentialPort    stdNotation;
    private final IrbNotationReferentialPort    irbNotation;
    private final RiskWeightReferentialPort     riskWeightReferential;
    private final RwaResultsPort                rwaResults;
    private final StdRwaCalculator              stdCalculator;
    private final IrbaFoundationRwaCalculator   irbaCalculator;

    public ComputeRwa(ExposureLoaderPort exposureLoader,
                      FacilityLoaderPort facilityLoader,
                      CcfReferentialPort ccfReferential,
                      StdNotationReferentialPort stdNotation,
                      IrbNotationReferentialPort irbNotation,
                      RiskWeightReferentialPort riskWeightReferential,
                      RwaResultsPort rwaResults) {
        this.exposureLoader        = exposureLoader;
        this.facilityLoader        = facilityLoader;
        this.ccfReferential        = ccfReferential;
        this.stdNotation           = stdNotation;
        this.irbNotation           = irbNotation;
        this.riskWeightReferential = riskWeightReferential;
        this.rwaResults            = rwaResults;
        this.stdCalculator         = new StdRwaCalculator();
        this.irbaCalculator        = new IrbaFoundationRwaCalculator();
    }

    public void execute(LocalDate asOfDate) {
        log.info("=== RWA Computation starting — asOfDate: {} ===", asOfDate);

        List<Exposure> exposures = exposureLoader.loadFor(asOfDate);
        Map<String, Facility> facilities = facilityLoader.loadAll();
        log.info("Loaded {} exposure(s) and {} facilit(ies)", exposures.size(), facilities.size());

        List<RwaResult>       computed = new ArrayList<>();
        List<RejectedExposure> rejected = new ArrayList<>();

        for (Exposure exposure : exposures) {
            Facility facility = facilities.get(exposure.facilityId());
            if (facility == null) {
                log.warn("REJECTED {} — facility {} not found", exposure.exposureId(), exposure.facilityId());
                rejected.add(new RejectedExposure(
                        exposure.exposureId(), exposure.facilityId(),
                        exposure.counterpartyId(),
                        "Facility " + exposure.facilityId() + " not found"));
                continue;
            }

            BigDecimal ccfPct = ccfReferential.findCcfPct(facility.facilityType())
                    .orElse(BigDecimal.ZERO);
            BigDecimal ead = computeEad(exposure.drawn(), exposure.undrawn(), ccfPct);

            switch (facility.approachType()) {
                case STD             -> processStd(exposure, facility, ead, ccfPct, asOfDate, computed, rejected);
                case IRBA_FOUNDATION -> processIrba(exposure, facility, ead, ccfPct, asOfDate, computed, rejected);
            }
        }

        logSummary(asOfDate, computed, rejected);
        rwaResults.write(asOfDate, computed, rejected);
    }

    private void processStd(Exposure exposure, Facility facility,
                              BigDecimal ead, BigDecimal ccfPct, LocalDate asOfDate,
                              List<RwaResult> computed, List<RejectedExposure> rejected) {

        ExternalRating rating = stdNotation
                .findRating(exposure.counterpartyId(), asOfDate)
                .orElse(ExternalRating.UNRATED);

        Optional<BigDecimal> riskWeightPct = riskWeightReferential
                .findRiskWeightPct(facility.exposureClass(), rating);

        if (riskWeightPct.isEmpty()) {
            log.warn("REJECTED {} — no risk weight for ({}, {})",
                    exposure.exposureId(), facility.exposureClass(), rating);
            rejected.add(new RejectedExposure(
                    exposure.exposureId(), exposure.facilityId(), exposure.counterpartyId(),
                    "No risk weight for (" + facility.exposureClass() + ", " + rating + ")"));
            return;
        }

        RwaResult result = stdCalculator.compute(exposure, facility, ead, ccfPct, rating, riskWeightPct.get());
        log.info("  {} [STD] cpty={} class={} rating={} RW={}% EAD={} RWA={}",
                exposure.exposureId(), exposure.counterpartyId(),
                facility.exposureClass(), rating,
                riskWeightPct.get(), ead, result.rwa());
        computed.add(result);
    }

    private void processIrba(Exposure exposure, Facility facility,
                               BigDecimal ead, BigDecimal ccfPct, LocalDate asOfDate,
                               List<RwaResult> computed, List<RejectedExposure> rejected) {

        Optional<Double> pd = irbNotation.findPd(exposure.counterpartyId(), asOfDate);
        if (pd.isEmpty()) {
            log.warn("REJECTED {} — no internal PD for counterparty {} on {}",
                    exposure.exposureId(), exposure.counterpartyId(), asOfDate);
            rejected.add(new RejectedExposure(
                    exposure.exposureId(), exposure.facilityId(), exposure.counterpartyId(),
                    "No internal PD for counterparty " + exposure.counterpartyId() + " on " + asOfDate));
            return;
        }

        RwaResult result = irbaCalculator.compute(exposure, facility, ead, ccfPct, pd.get());
        String matLabel = facility.maturityYears() != null
                ? String.format("%.1fy", facility.maturityYears()) : "n/a (retail)";
        log.info("  {} [IRBA-F] cpty={} class={} PD={}% LGD={}% M={} RW={}% EAD={} RWA={}",
                exposure.exposureId(), exposure.counterpartyId(),
                facility.exposureClass(),
                String.format("%.4f", pd.get() * 100),
                String.format("%.1f", facility.lgdType().lgdFraction() * 100),
                matLabel,
                result.riskWeightPct(), ead, result.rwa());
        computed.add(result);
    }

    private static BigDecimal computeEad(BigDecimal drawn, BigDecimal undrawn, BigDecimal ccfPct) {
        return drawn.add(undrawn.multiply(ccfPct).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP));
    }

    private void logSummary(LocalDate asOfDate, List<RwaResult> computed, List<RejectedExposure> rejected) {
        BigDecimal totalEad = computed.stream()
                .map(RwaResult::ead).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalRwa = computed.stream()
                .map(RwaResult::rwa).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal capital  = totalRwa.multiply(BigDecimal.valueOf(0.08)).setScale(2, RoundingMode.HALF_UP);

        log.info("=== SUMMARY {} ===", asOfDate);
        log.info("  Computed : {}", computed.size());
        log.info("  Rejected : {}", rejected.size());
        log.info("  Total EAD: {}", totalEad);
        log.info("  Total RWA: {}", totalRwa);
        log.info("  Capital requirement (8%): {}", capital);
    }
}
