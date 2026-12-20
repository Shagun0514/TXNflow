package com.txnflow.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RiskRecoveryRequest(@NotBlank @Size(max = 500) String note) { }
