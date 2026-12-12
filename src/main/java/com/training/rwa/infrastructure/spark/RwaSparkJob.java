package com.training.rwa.infrastructure.spark;

import com.training.rwa.domain.*;
import org.apache.spark.SparkConf;
import org.apache.spark.api.java.JavaRDD;
import org.apache.spark.api.java.JavaSparkContext;
import org.apache.spark.broadcast.Broadcast;
import org.apache.spark.sql.SparkSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Spark entry point for the RWA calculator.
 *
 * <p><b>Execution model</b>
 * <pre>
 *   Driver (this class)                      Executors (each worker JVM)
 *   ─────────────────────────────────────    ────────────────────────────────────────
 *   1. Load all referentials from JSON → plain Maps
 *   3. Broadcast Maps to all executors  ──►  3'. Store Maps in executor-local cache
 *   4. Load exposures + facilities
 *   5. Parallelise exposure list        ──►  5'. Each executor processes its partition
 *                                            6'. StdRwaCalculator / IrbaFoundationRwaCalculator
 *                                                run entirely in the executor JVM
 *   7. Collect results back to driver  ◄──  7'. Return ProcessingResult per exposure
 *   8. Write output JSON (driver-side)
 * </pre>
 *
 * <p><b>How to run</b>
 * <pre>
 *   # Standalone / local test (no cluster needed):
 *   java -jar rwa-calculator-1.0-SNAPSHOT.jar --master local[*] \
 *       --asOfDate 2024-12-31 --inputDir ./src/main/resources/input --outputDir ./output
 *
 *   # Against the K8s Spark cluster (via spark-submit inside the rwa-job pod):
 *   /opt/spark/bin/spark-submit \
 *       --master spark://spark-master:7077 --deploy-mode client \
 *       /app/rwa-calculator-1.0-SNAPSHOT.jar \
 *       --asOfDate 2024-12-31 --inputDir /data/input --outputDir /data/output
 * </pre>
 */
public class RwaSparkJob {

    private static final Logger log = LoggerFactory.getLogger(RwaSparkJob.class);

    public static void main(String[] args) throws Exception {

        // ── argument parsing ───────────────────────────────────────────────────
        String asOfDateArg = arg(args, "--asOfDate", "2024-12-31");
        String inputDir    = arg(args, "--inputDir",  "./src/main/resources/input");
        String outputDir   = arg(args, "--outputDir", "./output");
        String master      = arg(args, "--master",    null);           // null = use spark-submit's --master
        LocalDate asOfDate = LocalDate.parse(asOfDateArg);

        log.info("=== RWA Spark Job — asOfDate: {} ===", asOfDate);

        // ── Spark session ──────────────────────────────────────────────────────
        SparkConf conf = new SparkConf().setAppName("RWA Calculator — " + asOfDate);
        if (master != null) conf.setMaster(master);    // override for local runs

        SparkSession spark = SparkSession.builder().config(conf).getOrCreate();

        try (JavaSparkContext jsc = new JavaSparkContext(spark.sparkContext())) {
            jsc.setLogLevel("WARN");

            // ── 1. Load referentials on the driver ───────────────────────────
            // Pipeline: SQLite → entry overrides (putAll) → SQL overrides (Spark temp view)
            log.info("Loading referentials from {} …", inputDir);
            Broadcast<Map<FacilityType, BigDecimal>>   ccfBC;
            Broadcast<Map<String, ExternalRating>>     stdBC;
            Broadcast<Map<String, Double>>             irbBC;
            Broadcast<Map<String, BigDecimal>>         rwBC;
            Broadcast<Map<String, Facility>>           facBC;

            JsonInputLoader loader = new JsonInputLoader();

            try (SparkReferentialLoader refLoader = new SparkReferentialLoader(spark, inputDir)) {
                ccfBC = jsc.broadcast(refLoader.loadCcfMap());
                stdBC = jsc.broadcast(refLoader.loadStdNotationMap(asOfDate));
                irbBC = jsc.broadcast(refLoader.loadIrbNotationMap(asOfDate));
                rwBC  = jsc.broadcast(refLoader.loadRiskWeightMap());
            }

            // ── 2. Load input files on the driver ─────────────────────────────
            log.info("Loading exposures + facilities from {} …", inputDir);
            List<Exposure>          exposures  = loader.loadExposures(inputDir, asOfDate);
            Map<String, Facility>   facilities = loader.loadFacilities(inputDir);
            facBC = jsc.broadcast(facilities);

            log.info("Distributing {} exposure(s) across executors …", exposures.size());

            // ── 3. Distribute processing across the cluster ───────────────────
            SparkRwaProcessor processor =
                    new SparkRwaProcessor(ccfBC, stdBC, irbBC, rwBC, facBC);

            // Parallelise the exposure list; Spark will split this into partitions
            // assigned to available executor cores.
            int partitions = Math.max(1, Math.min(exposures.size(),
                    jsc.defaultParallelism()));

            JavaRDD<ProcessingResult> results = jsc
                    .parallelize(exposures, partitions)
                    .map(exp -> processor.process(exp, asOfDate));

            // ── 4. Collect results to the driver and write JSON ───────────────
            List<RwaResult>       computed = results.filter(ProcessingResult::isComputed)
                                                    .map(ProcessingResult::rwaResult).collect();
            List<RejectedExposure> rejected = results.filter(ProcessingResult::isRejected)
                                                     .map(ProcessingResult::rejection).collect();

            log.info("Computed: {}   Rejected: {}", computed.size(), rejected.size());
            new JsonResultWriter().write(outputDir, asOfDate, computed, rejected);
        }
    }

    private static String arg(String[] args, String name, String defaultValue) {
        for (int i = 0; i < args.length - 1; i++) {
            if (name.equals(args[i])) return args[i + 1];
        }
        return defaultValue;
    }
}
