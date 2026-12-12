package com.training.rwa.application;

import java.time.LocalDate;
import java.util.Optional;

public interface IrbNotationReferentialPort {
    Optional<Double> findPd(String counterpartyId, LocalDate asOfDate);
}
