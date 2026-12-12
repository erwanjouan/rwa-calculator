package com.training.rwa.domain;

// Basel III Standardized Approach rating buckets (CRR2 / BCBS d424)
public enum ExternalRating {
    AAA_AA,    // AAA to AA-
    A,         // A+ to A-
    BBB,       // BBB+ to BBB-
    BB,        // BB+ to BB-
    B,         // B+ to B-
    BELOW_B,   // CCC+ and below
    UNRATED
}
