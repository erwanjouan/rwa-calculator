package com.training.rwa.infrastructure.spark;

import com.training.rwa.domain.RejectedExposure;
import com.training.rwa.domain.RwaResult;

import java.io.Serial;
import java.io.Serializable;

/**
 * Tagged union returned by {@link SparkRwaProcessor} for every Exposure.
 * Exactly one of the two fields is non-null.
 * Serializable so Spark can shuffle it between driver and executor.
 */
public record ProcessingResult(
        RwaResult        rwaResult,
        RejectedExposure rejection
) implements Serializable {

    @Serial private static final long serialVersionUID = 1L;

    static ProcessingResult computed(RwaResult r)      { return new ProcessingResult(r, null); }
    static ProcessingResult rejected(RejectedExposure r) { return new ProcessingResult(null, r); }

    boolean isComputed() { return rwaResult  != null; }
    boolean isRejected() { return rejection  != null; }
}
