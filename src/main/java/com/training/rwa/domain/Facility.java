package com.training.rwa.domain;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * A Facility is the legal credit agreement between the bank and a counterparty.
 * It defines the contractual terms — what the bank has committed to lend, under
 * what conditions, and for how long. It does NOT record how much is actually
 * outstanding at any given date; that is the role of {@link Exposure}.
 *
 * <p><b>Real-life example:</b><br>
 * BNP Paribas Corporate Banking signs a contract with Renault SA on 01/03/2023:
 * <ul>
 *   <li>Facility type: revolving credit line</li>
 *   <li>Limit: €10,000,000</li>
 *   <li>Maturity: 3 years (expires 01/03/2026)</li>
 *   <li>Exposure class: CORPORATE — Renault is a non-financial corporation</li>
 *   <li>Approach: IRBA_FOUNDATION — the bank has an approved internal model for Renault</li>
 *   <li>LGD type: SENIOR_UNSECURED (45%) — no collateral, pari passu with other senior creditors</li>
 * </ul>
 * This facility record is created once at inception and updated only when the
 * contract terms change (e.g. renewal, amendment). It is static master data.
 *
 * <p><b>Relationship to Exposure:</b><br>
 * One Facility generates many Exposures — one snapshot per reporting date.
 * The Facility answers "what did we agree to lend?";
 * the Exposure answers "how much is actually at risk today?".
 */
public record Facility(
        String facilityId,
        String counterpartyId,

        // The instrument type determines the CCF applied to the undrawn portion.
        // A revolving credit (CCF 75%) is more likely to be drawn before default
        // than an uncommitted line (CCF 0%) that the bank can cancel at any time.
        FacilityType facilityType,

        // The maximum amount the bank has committed to lend under this agreement.
        // It is NOT the amount currently at risk — see Exposure.drawn for that.
        BigDecimal limit,

        String currency,

        // Drives the STD risk weight lookup table (sovereign 0%, retail 75%, etc.)
        // and selects the correct F-IRB correlation formula.
        ExposureClass exposureClass,

        // STD: external rating → fixed regulatory risk weight.
        // IRBA_FOUNDATION: internal PD from IRB_NOTATION + regulatory LGD → capital formula.
        ApproachType approachType,

        LgdType lgdType,         // null when approachType = STD
        Double maturityYears     // null when approachType = STD or exposureClass = RETAIL
) implements Serializable {
    @Serial private static final long serialVersionUID = 1L;
}
