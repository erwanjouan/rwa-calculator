package com.training.rwa.infrastructure.spark;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.training.rwa.domain.RejectedExposure;
import com.training.rwa.domain.RwaResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

class JsonResultWriter {

    private static final Logger log = LoggerFactory.getLogger(JsonResultWriter.class);
    private static final BigDecimal CAPITAL_RATIO = BigDecimal.valueOf(0.08);

    private final ObjectMapper mapper;

    JsonResultWriter() {
        mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    private static final DateTimeFormatter TIMESTAMP_FMT =
            DateTimeFormatter.ofPattern("HH-mm-ss");

    void write(String outputDir, LocalDate asOfDate,
               List<RwaResult> computed, List<RejectedExposure> rejected) throws IOException {

        File dir  = new File(outputDir);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Cannot create output directory: " + outputDir);
        }
        LocalDateTime computedAt = LocalDateTime.now();
        String filename = "rwa-results-" + asOfDate + "T" + computedAt.format(TIMESTAMP_FMT) + ".json";
        File file = new File(dir, filename);

        BigDecimal totalEad = computed.stream().map(RwaResult::ead)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalRwa = computed.stream().map(RwaResult::rwa)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal capital  = totalRwa.multiply(CAPITAL_RATIO).setScale(2, RoundingMode.HALF_UP);

        OutputDocument doc = new OutputDocument(
                asOfDate, computedAt,
                new Summary(computed.size(), rejected.size(), totalEad, totalRwa, capital),
                computed.stream().map(ResultRow::from).toList(),
                rejected.stream()
                        .map(r -> new RejectedRow(r.exposureId(), r.facilityId(),
                                r.counterpartyId(), r.reason()))
                        .toList());

        mapper.writerWithDefaultPrettyPrinter().writeValue(file, doc);
        log.info("Results written → {}", file.getAbsolutePath());
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record OutputDocument(
            LocalDate asOfDate, LocalDateTime computedAt, Summary summary,
            List<ResultRow> computed, List<RejectedRow> rejected) {}

    record Summary(
            int computedCount, int rejectedCount,
            BigDecimal totalEad, BigDecimal totalRwa, BigDecimal capitalRequirementAt8Pct) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ResultRow(
            String exposureId, String facilityId, String counterpartyId,
            BigDecimal drawn, BigDecimal undrawn, BigDecimal ccfPct, BigDecimal ead,
            String exposureClass, String approachType,
            String externalRating,
            BigDecimal pd, BigDecimal lgdPct, BigDecimal maturityYears,
            BigDecimal riskWeightPct, BigDecimal rwa) {

        static ResultRow from(RwaResult r) {
            return new ResultRow(
                    r.exposureId(), r.facilityId(), r.counterpartyId(),
                    r.drawn(), r.undrawn(), r.ccfPct(), r.ead(),
                    r.exposureClass().name(), r.approachType().name(),
                    r.externalRating() != null ? r.externalRating().name() : null,
                    r.pd(), r.lgdPct(), r.maturityYears(),
                    r.riskWeightPct(), r.rwa());
        }
    }

    record RejectedRow(
            String exposureId, String facilityId, String counterpartyId, String reason) {}
}
