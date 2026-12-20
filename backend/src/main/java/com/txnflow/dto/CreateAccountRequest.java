package com.txnflow.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

public record CreateAccountRequest(
        @NotNull @Positive Long userId,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency) { }
