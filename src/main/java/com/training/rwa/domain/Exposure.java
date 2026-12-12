package com.training.rwa.domain;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * An Exposure is a point-in-time snapshot of the amount the bank actually has
 * at risk under a given {@link Facility} on a specific reporting date (asOfDate).
 * While a Facility defines what the bank agreed to lend, an Exposure records
 * what has been lent — and what could still be drawn — at the moment of measurement.
 *
 * <p><b>Real-life example (continuing the Renault facility):</b><br>
 * On 31/12/2024, the credit risk team extracts the exposure for FAC-RENAULT:
 * <ul>
 *   <li>Renault has drawn €8,500,000 of the €10M line to fund working capital.</li>
 *   <li>€1,500,000 remains undrawn — Renault can still request it at any time.</li>
 *   <li>EAD = 8,500,000 + 75% × 1,500,000 = <b>€9,625,000</b> (CCF applied to undrawn).</li>
 * </ul>
 * On 31/03/2025 the same facility may show drawn=€4M if Renault repaid part of the line.
 * Each quarter-end produces a new Exposure record; the Facility contract has not changed.
 *
 * <p><b>Why separate Facility and Exposure?</b><br>
 * The Facility is static master data (changes only on renegotiation).
 * The Exposure is volatile time-series data (changes daily as the borrower draws or repays).
 * Keeping them separate allows the RWA engine to run on any historical date by
 * joining the current Facility terms with the Exposure snapshot for that asOfDate,
 * without touching the contractual record.
 *
 * <p><b>EAD is not stored here</b> — it is derived by the use case:
 * {@code EAD = drawn + CCF(facilityType) × undrawn}.
 * Storing a pre-computed EAD would couple this record to a specific CCF referential version
 * and prevent reruns with updated regulatory parameters.
 */
public record Exposure(
        String exposureId,

        // Foreign key to Facility — the calculator joins on this to retrieve
        // exposureClass, approachType, lgdType, maturityYears and facilityType (for CCF).
        String facilityId,

        // Used to look up the counterparty's rating in STD_NOTATION or its PD in IRB_NOTATION.
        String counterpartyId,

        // Amount already lent and outstanding on asOfDate.
        // Contributes 100% to EAD (drawn is always fully at risk).
        BigDecimal drawn,

        // Amount the borrower is entitled to draw but has not yet requested on asOfDate.
        // Contributes CCF × undrawn to EAD (not all undrawn commitments are called at default).
        BigDecimal undrawn,

        LocalDate asOfDate
) implements Serializable {
    @Serial private static final long serialVersionUID = 1L;
}
