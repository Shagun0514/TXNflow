package com.txnflow.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record TransferRequest(
        @NotNull @Positive Long senderAccountId,
        @NotNull @Positive Long receiverAccountId,
        @NotNull @Positive BigDecimal amount,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
        @Size(max = 128) @Pattern(regexp = "[A-Za-z0-9._:-]*") String deviceId) {

    public TransferRequest(Long senderAccountId, Long receiverAccountId, BigDecimal amount, String currency) {
        this(senderAccountId, receiverAccountId, amount, currency, null);
    }
}
