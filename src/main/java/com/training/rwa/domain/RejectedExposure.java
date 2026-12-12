package com.training.rwa.domain;

import java.io.Serial;
import java.io.Serializable;

public record RejectedExposure(
        String exposureId,
        String facilityId,
        String counterpartyId,
        String reason
) implements Serializable {
    @Serial private static final long serialVersionUID = 1L;
}
