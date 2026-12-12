# RWA Calculator — Training Tool

A minimalist **Risk-Weighted Assets** calculator for credit risk training, implementing both the **Basel III Standardized Approach (STD)** and the **Foundation Internal Ratings-Based Approach (F-IRB)**.

---

## Architecture

Clean Architecture — domain has zero external dependencies.

```
External World
      ↓
Infrastructure  (Spark 3.5.1 on K8s, JSON referentials, Jackson shaded)
      ↓
Application     (use case ComputeRwa + port interfaces)
      ↓
Domain          (pure Java — Exposure, Facility, formulas)
```

**Domain layer** (`domain/`) — pure Java, no framework:
- `Exposure`, `Facility`, `RwaResult`, `RejectedExposure` — records (Serializable for Spark)
- `ExposureClass`, `FacilityType`, `ApproachType`, `LgdType`, `ExternalRating` — enums
- `StdRwaCalculator` — STD formula
- `IrbaFoundationRwaCalculator` — Basel III F-IRB formula (pure Java Math)
- `NormalDistribution` — Acklam rational approximation (max error ~1e-9, no external library)

**Infrastructure layer** (`infrastructure/spark/`):
- `RwaSparkJob` — driver: loads referentials, broadcasts Maps, parallelises exposures
- `SparkRwaProcessor` — executor-side: resolves broadcast values, calls domain calculators
- `SQLiteReferentialLoader` — queries the SQLite referential database (driver-side only)
- `ReferentialOverrideLoader` — merges optional JSON overrides on top of SQLite values
- `JsonInputLoader` / `JsonResultWriter` — filesystem JSON I/O (Jackson relocated to avoid Spark conflict)

**Referential data** (SQLite database `referential.db`, loaded on the driver for a single `asOfDate`):

| Table | Key | Value |
|---|---|---|
| `CCF_REFERENTIAL` | facility type | Credit Conversion Factor % |
| `STD_NOTATION` | counterparty + asOfDate | external rating |
| `IRB_NOTATION` | counterparty + asOfDate | internal PD |
| `RISK_WEIGHT` | exposure class + rating | risk weight % |

---

## Deployment and computation protocol

The job runs in **client deploy mode**: the driver (`RwaSparkJob`) executes inside the `rwa-job` K8s pod, while executors run inside the `spark-worker` pods. The Spark master (`spark-master` pod) acts as a resource broker only — it assigns worker slots to the application and then steps out of the data path entirely.

```
  rwa-job pod (driver)              spark-master pod        spark-worker pods (executors)
  ─────────────────────────────     ───────────────         ──────────────────────────────────────
  RwaSparkJob
  SparkReferentialLoader                                     SparkRwaProcessor
  JsonInputLoader                                            StdRwaCalculator
  JsonResultWriter                                           IrbaFoundationRwaCalculator

  ① REGISTRATION  ──────────────► app-XXXX registered
                                  2 worker slots allocated ──────────────────────────────────────►

  ② BROADCAST (Netty, driver → all executors, one-shot per variable)
     5 Maps serialised and pushed via BlockManager:
     ccfMap, stdMap, irbMap, rwMap, facilityMap  ──────────────────────────────────────────────►
                                                              stored in executor-local BlockManager
                                                              (never re-fetched for this application)

  ③ TASK DISPATCH (Netty RPC, one message per partition)
     SparkRwaProcessor closure  ──────────────────────────────────────────────────────────────►
     + List<Exposure> partition                               for each Exposure in partition:
                                                                broadcast values resolved from
                                                                local cache (no network hop)
                                                                process(exposure, asOfDate)
                                                                → StdRwaCalculator  or
                                                                  IrbaFoundationRwaCalculator

  ④ RESULT COLLECTION (Netty block transfer, executor → driver)
     List<ProcessingResult> ◄─────────────────────────────────────────────────────────────────
                                                              (one result record per exposure)

  ⑤ WRITE (driver-side, local filesystem / PVC)
     JsonResultWriter → rwa-results-{asOfDate}.json
```

**Key design points:**

- Referential Maps are broadcast **once** per application run. Each executor resolves them from its local `BlockManager` cache on every task — no network round-trip per exposure.
- The domain calculators (`StdRwaCalculator`, `IrbaFoundationRwaCalculator`) carry no instance state, so they are cheaply serialised as part of the `SparkRwaProcessor` closure alongside the broadcast handles.
- Only `Exposure` records cross the wire in step ③ — `Facility` data travels as a broadcast Map, so the per-task payload is small regardless of portfolio size.
- The driver's advertised address (`spark.driver.host = POD_IP`) is the job pod's own cluster IP. Executors connect directly to it for result delivery, bypassing the master entirely.

---

## Referential overrides

The SQLite database (`referential.db`) holds the canonical referential values and is **never modified** at runtime. A companion file `referentialOverrides.json` — placed alongside the other input files — lets you selectively override any value for a given run without touching the database. This is useful for scenario analysis (stress-testing CCF assumptions, overriding a single counterparty PD ahead of quarter-end, etc.).

### Loading pipeline

```
SQLite (referential.db)
      ↓  loadXxxMap()
   base Map
      ↓  Map.putAll(entries overrides)       ← key/value replacements from "entries" blocks
   merged Map
      ↓  Spark SQL SELECT                    ← expression-based transform from "sql" block (optional)
   final Map
      ↓  jsc.broadcast()
   executor-local BlockManager cache
```

Each step is optional and independent per table. The SQLite file is read-only throughout.

### File format

`referentialOverrides.json` is an array of override blocks. Each block targets one table and carries either an `entries` list, a `sql` string, or both (entries applied first, then SQL).

```json
[
  {
    "target": "CCF_REFERENTIAL",
    "entries": [
      { "facilityType": "LOAN",             "ccfPct": 98.00 },
      { "facilityType": "REVOLVING_CREDIT", "ccfPct": 74.00 }
    ]
  },
  {
    "target": "STD_NOTATION",
    "entries": [
      { "counterpartyId": "CPTY-001", "asOfDate": "2024-12-31", "externalRating": "BBB" }
    ]
  },
  {
    "target": "IRB_NOTATION",
    "sql": "SELECT counterparty_id, CASE WHEN counterparty_id = 'CPTY-002' THEN 0.5 ELSE pd END AS pd FROM IRB_NOTATION"
  }
]
```

### entries blocks

Simple key/value replacements. Each entry has the same shape as the corresponding SQLite table row. Any key not listed is left unchanged.

| target | entry fields |
|---|---|
| `CCF_REFERENTIAL` | `facilityType`, `ccfPct` |
| `STD_NOTATION` | `counterpartyId`, `asOfDate`, `externalRating` |
| `IRB_NOTATION` | `counterpartyId`, `asOfDate`, `pd` |
| `RISK_WEIGHT` | `exposureClass`, `externalRating`, `riskWeightPct` |

### sql blocks

A `sql` value is a **plain Spark SQL `SELECT`** that returns the full replacement dataset for the target table. Before the query runs, the driver registers the current Map (SQLite values + any entry overrides already applied) as a session-scoped temp view named after the target. The SELECT reads from that view and may apply any Spark SQL expression — `CASE`, arithmetic, subqueries, joins with other views.

The SELECT must return the exact columns of the target's temp view schema:

| target | columns |
|---|---|
| `CCF_REFERENTIAL` | `facility_type STRING`, `ccf_pct DECIMAL(10,2)` |
| `STD_NOTATION` | `counterparty_id STRING`, `external_rating STRING` |
| `IRB_NOTATION` | `counterparty_id STRING`, `pd DOUBLE` |
| `RISK_WEIGHT` | `exposure_class STRING`, `external_rating STRING`, `risk_weight_pct DECIMAL(10,2)` |

The SQLite file and the original Maps are never modified. Temp views are session-scoped and discarded when the job ends.

If `referentialOverrides.json` is absent the job runs entirely from SQLite values.

---

## How to run

### Option A — Docker (single container, Spark local mode)

```bash
# 1. Build the fat JAR
mvn clean package

# 2. Build the base image (Spark 3.5.1 on Java 17)
docker build -f docker/Dockerfile.spark-java17 -t spark-java17:3.5.1 .

# 3. Build the job image
docker build -t rwa-calculator:latest .

# 4. Run
docker run --rm \
  -v $(pwd)/output:/data/output \
  rwa-calculator:latest \
  /opt/spark/bin/spark-submit \
  --master "local[2]" \
  /app/rwa-calculator-1.0-SNAPSHOT.jar \
  --asOfDate 2024-12-31 \
  --inputDir /data/input \
  --outputDir /data/output
```

### Option B — Kubernetes (Docker Desktop)

```bash
# 1-3. Build JAR and images as above, then:

# 4. Apply PVC and cluster
kubectl apply -f k8s/data-volume.yaml
kubectl apply -f k8s/spark-cluster.yaml

# 5. Wait for master + workers to be ready
kubectl rollout status deployment/spark-master -n rwa-spark
kubectl rollout status deployment/spark-worker  -n rwa-spark

# 6. Submit the job
kubectl apply -f k8s/rwa-job.yaml

# 7. Watch logs
kubectl logs -f job/rwa-job -n rwa-spark

# 8. Re-run (clean previous job first)
kubectl delete job rwa-job -n rwa-spark
kubectl apply  -f k8s/rwa-job.yaml
```

Master Web UI available at http://localhost:30080 once the cluster is up.

Result is written to `output/rwa-results-{asOfDate}T{HH-mm-ss}.json`.

---

## Input files

### `facilities.json`

Master data for each credit facility.

| Field | Type | Required | Notes |
|---|---|---|---|
| `facilityId` | String | yes | unique identifier |
| `counterpartyId` | String | yes | links to notation referential |
| `facilityType` | enum | yes | `LOAN`, `REVOLVING_CREDIT`, `BOND`, `GUARANTEE`, `UNCOMMITTED_LINE` |
| `limit` | decimal | yes | nominal credit limit |
| `currency` | String | yes | ISO code |
| `exposureClass` | enum | yes | `SOVEREIGN`, `BANK`, `CORPORATE`, `RETAIL` |
| `approachType` | enum | yes | `STD` or `IRBA_FOUNDATION` |
| `lgdType` | enum | IRBA only | `SENIOR_UNSECURED` (45%), `SUBORDINATED` (75%), `SECURED` (25%) |
| `maturityYears` | decimal | IRBA non-retail | effective maturity in years, capped to [1, 5] |

### `exposures.json`

Point-in-time drawn/undrawn amounts per facility, filtered by `asOfDate`.

| Field | Type | Notes |
|---|---|---|
| `exposureId` | String | unique identifier |
| `facilityId` | String | must exist in facilities.json |
| `counterpartyId` | String | must exist in notation referential |
| `drawn` | decimal | outstanding balance |
| `undrawn` | decimal | committed but undrawn amount |
| `asOfDate` | date | ISO format `yyyy-MM-dd` |

---

## Output file

```json
{
  "asOfDate": "2024-12-31",
  "computedAt": "...",
  "summary": {
    "computedCount": 8,
    "rejectedCount": 0,
    "totalEad": 62462500.00,
    "totalRwa": 32641144.69,
    "capitalRequirementAt8Pct": 2611291.58
  },
  "computed": [ ... ],
  "rejected": [ ... ]
}
```

STD rows include `externalRating`; IRBA rows include `pd`, `lgdPct`, `maturityYears`. Null fields are omitted.

---

## Computation formulas

### Step 1 — EAD (Exposure at Default)

```
EAD = drawn + CCF × undrawn
```

`CCF` (Credit Conversion Factor) is loaded from `CCF_REFERENTIAL` by facility type:

| Facility type | CCF | Rationale |
|---|---|---|
| `LOAN` | 100% | Term commitment is fully at risk |
| `REVOLVING_CREDIT` | 75% | Revolving lines can be drawn at any time |
| `BOND` | 100% | On-balance-sheet, fully drawn |
| `GUARANTEE` | 100% | Full contingent exposure |
| `UNCOMMITTED_LINE` | 0% | Bank can cancel at will — no regulatory commitment |

---

### Step 2a — STD: Risk Weight lookup

```
RWA = EAD × RW(ExposureClass, ExternalRating)
```

Risk weights from Basel III SA / CRR2 Art. 114-134:

| | AAA–AA | A | BBB | BB | B | Below B | Unrated |
|---|---|---|---|---|---|---|---|
| **Sovereign** | 0% | 20% | 50% | 100% | 100% | 150% | 100% |
| **Bank** | 20% | 50% | 50% | 100% | 100% | 150% | 50% |
| **Corporate** | 20% | 50% | 100% | 100% | 150% | 150% | 100% |
| **Retail** | 75% | 75% | 75% | 75% | 75% | 75% | 75% |

If the counterparty has no entry in `STD_NOTATION`, it falls back to **UNRATED**.

---

### Step 2b — F-IRB: Basel III capital formula

Source: BCBS d424 §3 / CRR2 Art. 153-162.

#### 2b.1 — Asset value correlation R(PD)

Measures how much a borrower's default probability is driven by the common (systemic) risk factor versus idiosyncratic risk.

**Non-retail** (sovereign, bank, corporate):

```
R = 0.12 × f + 0.24 × (1 − f)      where  f = (1 − e^(−50·PD)) / (1 − e^(−50))
```

- When PD → 0 (high-grade): R → **24%** — investment-grade borrowers are highly correlated to the economic cycle.
- When PD → 1 (distressed): R → **12%** — high-PD borrowers default for idiosyncratic reasons.

**Retail:**

```
R = 0.03 × f + 0.16 × (1 − f)      where  f = (1 − e^(−35·PD)) / (1 − e^(−35))
```

Range [3%, 16%] — retail exposures are far more idiosyncratic than corporate.

#### 2b.2 — Maturity adjustment (non-retail only)

Longer maturities give more time for credit quality to deteriorate before the position can be exited.

```
b(PD) = [0.11852 − 0.05478 × ln(PD)]²

MA(M, PD) = (1 + (M − 2.5) × b) / (1 − 1.5 × b)
```

- Baseline M = 2.5 years → MA = 1 (no adjustment).
- M = 5 years → MA > 1 (capital increases).
- M = 1 year → MA < 1 (capital decreases).
- Retail: no maturity adjustment (MA = 1 implicitly).

#### 2b.3 — Capital requirement K

```
K = max(0, [LGD · N(arg) − PD · LGD] · MA)

arg = (1−R)^(−½) · N⁻¹(PD) + (R/(1−R))^(½) · N⁻¹(0.999)
```

Where:
- `N` = standard normal CDF; `N⁻¹` = its inverse (quantile)
- `LGD · N(arg)` = expected loss in a **99.9% stress scenario** (1-in-1000-year downturn)
- `PD · LGD` = expected loss (mean, already provisioned)
- `K` = **unexpected loss** = the capital the bank must hold

Regulatory LGD values under F-IRB (Art. 161 CRR2):

| `LgdType` | LGD |
|---|---|
| `SENIOR_UNSECURED` | 45% |
| `SUBORDINATED` | 75% |
| `SECURED` | 25% |

#### 2b.4 — Risk weight and RWA

```
RW = K × 12.5          (since minimum capital ratio = 8% = 1/12.5)
RWA = EAD × RW
```

#### Worked example — EXP-002 (German bank bond, IRBA-F)

```
PD = 0.30%, LGD = 45%, M = 2.0y, EAD = 5,000,000

f   = (1 − e^(−0.15)) / 1 ≈ 0.139      →  R ≈ 0.223
b   = (0.11852 − 0.05478 × ln(0.003))² ≈ 0.191
MA  = (1 − 0.5×0.191) / (1 − 1.5×0.191) ≈ 1.27

arg = (0.777)^(−½) × (−2.75) + (0.287)^(½) × 3.09 ≈ −1.46
N(arg) ≈ 0.072

K   = (0.45 × 0.072 − 0.003 × 0.45) × 1.27 ≈ 3.93%
RW  = 3.93% × 12.5 ≈ 49.2%
RWA = 5,000,000 × 0.492 ≈ 2,459,693
```

---

## Sample portfolio (asOfDate 2024-12-31)

| Exposure | Counterparty | Approach | Class | Key input | EAD | RW | RWA |
|---|---|---|---|---|---|---|---|
| EXP-001 | French corporate | STD | CORPORATE | BBB | 10,000,000 | 100% | 10,000,000 |
| EXP-002 | German bank bond | IRBA-F | BANK | PD=0.30% | 5,000,000 | 49.2% | 2,459,693 |
| EXP-003 | French government | STD | SOVEREIGN | AAA_AA | 20,000,000 | 0% | 0 |
| EXP-004 | SME (unrated) | STD | CORPORATE | UNRATED | 2,000,000 | 100% | 2,000,000 |
| EXP-005 | Spanish corporate | IRBA-F | CORPORATE | PD=1.50% | 7,000,000 | 99.2% | 6,942,452 |
| EXP-006 | Italian sub-debt | IRBA-F | CORPORATE | PD=3.00% | 3,000,000 | 265.7% | 7,970,813 |
| EXP-007 | UK bank | STD | BANK | AAA_AA | 15,000,000 | 20% | 3,000,000 |
| EXP-008 | Retail credit card | IRBA-F | RETAIL | PD=2.00% | 462,500 | 58.0% | 268,187 |
| **Total** | | | | | **62,462,500** | | **32,641,145** |

**Capital requirement (8%):** 2,611,292

> EXP-006 (265.7% RW) illustrates a high-PD + long-maturity + subordinated LGD combination — the maturity adjustment amplifies capital significantly for stressed borrowers.
# rwa-calculator
