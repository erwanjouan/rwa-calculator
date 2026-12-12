package com.training.rwa.infrastructure.spark;

import com.training.rwa.domain.ExternalRating;
import com.training.rwa.domain.FacilityType;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.RowFactory;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.types.DataTypes;
import org.apache.spark.sql.types.DecimalType;
import org.apache.spark.sql.types.StructField;
import org.apache.spark.sql.types.StructType;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Driver-side: loads referential Maps from SQLite, applies entry overrides,
 * then — when a {@code sql} block targets a table — registers the current Map
 * as a Spark SQL temp view and executes the statement against the session.
 *
 * <p>SQL overrides must be plain {@code SELECT} statements that return the full
 * replacement dataset for that table. Example for IRB_NOTATION:
 * <pre>
 *   SELECT counterparty_id,
 *          CASE WHEN counterparty_id = 'CPTY-002' THEN 0.5 ELSE pd END AS pd
 *   FROM IRB_NOTATION
 * </pre>
 * The table name in the {@code FROM} clause refers to a session-scoped temp view
 * populated from SQLite + entry overrides. The SQLite file is never modified.
 */
class SparkReferentialLoader implements AutoCloseable {

    static final String CCF_VIEW = "CCF_REFERENTIAL";
    static final String STD_VIEW = "STD_NOTATION";
    static final String IRB_VIEW = "IRB_NOTATION";
    static final String RW_VIEW  = "RISK_WEIGHT";

    private final SparkSession             spark;
    private final SQLiteReferentialLoader  db;
    private final ReferentialOverrideLoader overrides;

    SparkReferentialLoader(SparkSession spark, String inputDir) throws SQLException {
        this.spark     = spark;
        this.db        = new SQLiteReferentialLoader(inputDir);
        this.overrides = new ReferentialOverrideLoader(inputDir);
    }

    Map<FacilityType, BigDecimal> loadCcfMap() throws Exception {
        Map<FacilityType, BigDecimal> map = db.loadCcfMap();
        map.putAll(overrides.ccfOverrides());
        Optional<String> sql = overrides.sqlOverrideFor(CCF_VIEW);
        if (sql.isPresent()) {
            StructType schema = DataTypes.createStructType(new StructField[]{
                DataTypes.createStructField("facility_type", DataTypes.StringType,  false),
                DataTypes.createStructField("ccf_pct",       new DecimalType(10, 2), false)
            });
            toDataFrame(map.entrySet().stream()
                    .map(e -> RowFactory.create(e.getKey().name(), e.getValue()))
                    .collect(Collectors.toList()), schema)
                .createOrReplaceTempView(CCF_VIEW);
            map = spark.sql(sql.get())
                       .collectAsList().stream()
                       .collect(Collectors.toMap(
                               r -> FacilityType.valueOf(r.getString(0)),
                               r -> r.getDecimal(1)));
        }
        return map;
    }

    Map<String, ExternalRating> loadStdNotationMap(LocalDate asOfDate) throws Exception {
        Map<String, ExternalRating> map = db.loadStdNotationMap(asOfDate);
        map.putAll(overrides.stdNotationOverrides(asOfDate));
        Optional<String> sql = overrides.sqlOverrideFor(STD_VIEW);
        if (sql.isPresent()) {
            StructType schema = DataTypes.createStructType(new StructField[]{
                DataTypes.createStructField("counterparty_id", DataTypes.StringType, false),
                DataTypes.createStructField("external_rating", DataTypes.StringType, false)
            });
            toDataFrame(map.entrySet().stream()
                    .map(e -> RowFactory.create(e.getKey(), e.getValue().name()))
                    .collect(Collectors.toList()), schema)
                .createOrReplaceTempView(STD_VIEW);
            map = spark.sql(sql.get())
                       .collectAsList().stream()
                       .collect(Collectors.toMap(
                               r -> r.getString(0),
                               r -> ExternalRating.valueOf(r.getString(1))));
        }
        return map;
    }

    Map<String, Double> loadIrbNotationMap(LocalDate asOfDate) throws Exception {
        Map<String, Double> map = db.loadIrbNotationMap(asOfDate);
        map.putAll(overrides.irbNotationOverrides(asOfDate));
        Optional<String> sql = overrides.sqlOverrideFor(IRB_VIEW);
        if (sql.isPresent()) {
            StructType schema = DataTypes.createStructType(new StructField[]{
                DataTypes.createStructField("counterparty_id", DataTypes.StringType, false),
                DataTypes.createStructField("pd",              DataTypes.DoubleType, false)
            });
            toDataFrame(map.entrySet().stream()
                    .map(e -> RowFactory.create(e.getKey(), e.getValue()))
                    .collect(Collectors.toList()), schema)
                .createOrReplaceTempView(IRB_VIEW);
            map = spark.sql(sql.get())
                       .collectAsList().stream()
                       .collect(Collectors.toMap(
                               r -> r.getString(0),
                               r -> r.getDouble(1)));
        }
        return map;
    }

    Map<String, BigDecimal> loadRiskWeightMap() throws Exception {
        Map<String, BigDecimal> map = db.loadRiskWeightMap();
        map.putAll(overrides.riskWeightOverrides());
        Optional<String> sql = overrides.sqlOverrideFor(RW_VIEW);
        if (sql.isPresent()) {
            StructType schema = DataTypes.createStructType(new StructField[]{
                DataTypes.createStructField("exposure_class",  DataTypes.StringType,  false),
                DataTypes.createStructField("external_rating", DataTypes.StringType,  false),
                DataTypes.createStructField("risk_weight_pct", new DecimalType(10, 2), false)
            });
            // Composite key "CORPORATE_BBB" → ["CORPORATE", "BBB"];
            // split limit=2 handles ratings with underscores (e.g. AAA_AA, BELOW_B)
            toDataFrame(map.entrySet().stream()
                    .map(e -> {
                        String[] parts = e.getKey().split("_", 2);
                        return RowFactory.create(parts[0], parts[1], e.getValue());
                    })
                    .collect(Collectors.toList()), schema)
                .createOrReplaceTempView(RW_VIEW);
            map = spark.sql(sql.get())
                       .collectAsList().stream()
                       .collect(Collectors.toMap(
                               r -> r.getString(0) + "_" + r.getString(1),
                               r -> r.getDecimal(2)));
        }
        return map;
    }

    @Override
    public void close() throws Exception {
        db.close();
    }

    private Dataset<Row> toDataFrame(List<Row> rows, StructType schema) {
        return spark.createDataFrame(rows, schema);
    }
}
