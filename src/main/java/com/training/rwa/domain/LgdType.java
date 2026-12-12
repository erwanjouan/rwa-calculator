package com.training.rwa.domain;

// Regulatory LGD values under F-IRB (Basel III, Art. 161 CRR2)
public enum LgdType {
    SENIOR_UNSECURED(0.45),
    SUBORDINATED(0.75),
    SECURED(0.25);

    private final double lgdFraction;

    LgdType(double lgdFraction) {
        this.lgdFraction = lgdFraction;
    }

    public double lgdFraction() {
        return lgdFraction;
    }
}
