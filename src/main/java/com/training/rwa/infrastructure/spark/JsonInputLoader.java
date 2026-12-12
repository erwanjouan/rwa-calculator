package com.training.rwa.infrastructure.spark;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.training.rwa.domain.*;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Plain-Java JSON loader — no Spring, no classpath resources.
 * Reads from filesystem paths so both local runs and K8s volume mounts work identically.
 */
class JsonInputLoader {

    private final ObjectMapper mapper;

    JsonInputLoader() {
        mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    }

    List<Exposure> loadExposures(String inputDir, LocalDate asOfDate) throws IOException {
        ExposureRecord[] records = mapper.readValue(
                new File(inputDir, "exposures.json"), ExposureRecord[].class);
        return Arrays.stream(records)
                .filter(r -> asOfDate.equals(r.asOfDate()))
                .map(r -> new Exposure(r.exposureId(), r.facilityId(), r.counterpartyId(),
                        r.drawn(), r.undrawn(), r.asOfDate()))
                .toList();
    }

    Map<String, Facility> loadFacilities(String inputDir) throws IOException {
        FacilityRecord[] records = mapper.readValue(
                new File(inputDir, "facilities.json"), FacilityRecord[].class);
        return Arrays.stream(records)
                .map(r -> new Facility(
                        r.facilityId(), r.counterpartyId(),
                        FacilityType.valueOf(r.facilityType()),
                        r.limit(), r.currency(),
                        ExposureClass.valueOf(r.exposureClass()),
                        ApproachType.valueOf(r.approachType()),
                        r.lgdType()      != null ? LgdType.valueOf(r.lgdType())      : null,
                        r.maturityYears()))
                .collect(Collectors.toMap(Facility::facilityId, Function.identity()));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ExposureRecord(
            String exposureId, String facilityId, String counterpartyId,
            BigDecimal drawn, BigDecimal undrawn, LocalDate asOfDate) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record FacilityRecord(
            String facilityId, String counterpartyId, String facilityType,
            BigDecimal limit, String currency, String exposureClass,
            String approachType, String lgdType, Double maturityYears) {}
}
