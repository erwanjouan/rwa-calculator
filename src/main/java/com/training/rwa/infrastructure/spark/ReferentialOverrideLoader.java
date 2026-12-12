package com.training.rwa.infrastructure.spark;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.training.rwa.domain.ExternalRating;
import com.training.rwa.domain.FacilityType;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/**
 * Reads referentialOverrides.json — an array of override blocks, each targeting
 * one referential table via either an {@code entries} list or a {@code sql} string.
 *
 * <p>Entry blocks produce partial Maps merged on top of SQLite values.
 * SQL blocks contain Spark SQL statements (see {@link SparkReferentialLoader})
 * applied against a session-scoped temp view of the target table.
 *
 * <p>The file is optional — absent file or absent block is a silent no-op.
 */
class ReferentialOverrideLoader {

    private final ObjectMapper mapper;
    private final File         overrideFile;
    private List<OverrideBlock> cachedBlocks;

    ReferentialOverrideLoader(String inputDir) {
        this.mapper      = new ObjectMapper().registerModule(new JavaTimeModule());
        this.overrideFile = new File(inputDir, "referentialOverrides.json");
    }

    // ── entries-based overrides ───────────────────────────────────────────────

    Map<FacilityType, BigDecimal> ccfOverrides() throws IOException {
        return entriesFor("CCF_REFERENTIAL").stream()
                .collect(Collectors.toMap(
                        n -> FacilityType.valueOf(n.get("facilityType").asText()),
                        n -> n.get("ccfPct").decimalValue()));
    }

    Map<String, ExternalRating> stdNotationOverrides(LocalDate asOfDate) throws IOException {
        return entriesFor("STD_NOTATION").stream()
                .filter(n -> asOfDate.toString().equals(n.path("asOfDate").asText()))
                .collect(Collectors.toMap(
                        n -> n.get("counterpartyId").asText(),
                        n -> ExternalRating.valueOf(n.get("externalRating").asText())));
    }

    Map<String, Double> irbNotationOverrides(LocalDate asOfDate) throws IOException {
        return entriesFor("IRB_NOTATION").stream()
                .filter(n -> asOfDate.toString().equals(n.path("asOfDate").asText()))
                .collect(Collectors.toMap(
                        n -> n.get("counterpartyId").asText(),
                        n -> n.get("pd").asDouble()));
    }

    Map<String, BigDecimal> riskWeightOverrides() throws IOException {
        return entriesFor("RISK_WEIGHT").stream()
                .collect(Collectors.toMap(
                        n -> n.get("exposureClass").asText() + "_" + n.get("externalRating").asText(),
                        n -> n.get("riskWeightPct").decimalValue()));
    }

    // ── sql-based overrides ───────────────────────────────────────────────────

    Optional<String> sqlOverrideFor(String target) throws IOException {
        return blocks().stream()
                .filter(b -> target.equals(b.target) && b.sql != null)
                .map(b -> b.sql)
                .findFirst();
    }

    // ── internals ─────────────────────────────────────────────────────────────

    private List<JsonNode> entriesFor(String target) throws IOException {
        return blocks().stream()
                .filter(b -> target.equals(b.target) && b.entries != null && b.entries.isArray())
                .flatMap(b -> StreamSupport.stream(b.entries.spliterator(), false))
                .collect(Collectors.toList());
    }

    private List<OverrideBlock> blocks() throws IOException {
        if (cachedBlocks != null) return cachedBlocks;
        if (!overrideFile.exists()) {
            cachedBlocks = List.of();
            return cachedBlocks;
        }
        cachedBlocks = mapper.readerForListOf(OverrideBlock.class).readValue(overrideFile);
        return cachedBlocks;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    static class OverrideBlock {
        @JsonProperty("target")  String   target;
        @JsonProperty("entries") JsonNode entries;
        @JsonProperty("sql")     String   sql;
    }
}
