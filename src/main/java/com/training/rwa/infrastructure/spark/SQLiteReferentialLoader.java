package com.training.rwa.infrastructure.spark;

import com.training.rwa.domain.ExternalRating;
import com.training.rwa.domain.FacilityType;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

/**
 * Driver-side loader: opens the pre-populated SQLite referential database,
 * queries each referential table, and returns plain Maps that are then
 * broadcast by {@link RwaSparkJob} to all Spark executors.
 *
 * The file is expected at {inputDir}/referential.db.
 * SQLite is read-only from the driver's perspective — no schema creation,
 * no data mutation.
 */
class SQLiteReferentialLoader implements AutoCloseable {

    private final Connection connection;

    SQLiteReferentialLoader(String inputDir) throws SQLException {
        String url = "jdbc:sqlite:" + inputDir + "/referential.db";
        connection = DriverManager.getConnection(url);
    }

    Map<FacilityType, BigDecimal> loadCcfMap() throws SQLException {
        Map<FacilityType, BigDecimal> map = new HashMap<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT facility_type, ccf_pct FROM CCF_REFERENTIAL")) {
            while (rs.next()) {
                map.put(FacilityType.valueOf(rs.getString("facility_type")),
                        rs.getBigDecimal("ccf_pct"));
            }
        }
        return map;
    }

    Map<String, ExternalRating> loadStdNotationMap(LocalDate asOfDate) throws SQLException {
        Map<String, ExternalRating> map = new HashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT counterparty_id, external_rating FROM STD_NOTATION WHERE as_of_date = ?")) {
            ps.setString(1, asOfDate.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    map.put(rs.getString("counterparty_id"),
                            ExternalRating.valueOf(rs.getString("external_rating")));
                }
            }
        }
        return map;
    }

    Map<String, Double> loadIrbNotationMap(LocalDate asOfDate) throws SQLException {
        Map<String, Double> map = new HashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT counterparty_id, pd FROM IRB_NOTATION WHERE as_of_date = ?")) {
            ps.setString(1, asOfDate.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    map.put(rs.getString("counterparty_id"), rs.getDouble("pd"));
                }
            }
        }
        return map;
    }

    // Key: "EXPOSURE_CLASS_RATING" composite (e.g. "CORPORATE_BBB")
    Map<String, BigDecimal> loadRiskWeightMap() throws SQLException {
        Map<String, BigDecimal> map = new HashMap<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT exposure_class, external_rating, risk_weight_pct FROM RISK_WEIGHT")) {
            while (rs.next()) {
                String key = rs.getString("exposure_class") + "_" + rs.getString("external_rating");
                map.put(key, rs.getBigDecimal("risk_weight_pct"));
            }
        }
        return map;
    }

    @Override
    public void close() throws SQLException {
        connection.close();
    }
}
