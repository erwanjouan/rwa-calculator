package com.training.rwa.application;

import com.training.rwa.domain.ExternalRating;

import java.time.LocalDate;
import java.util.Optional;

public interface StdNotationReferentialPort {
    Optional<ExternalRating> findRating(String counterpartyId, LocalDate asOfDate);
}
