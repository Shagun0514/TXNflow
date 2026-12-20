package com.txnflow.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record ProvisionIdentityRequest(@Positive long userId,
                                       @NotBlank @Size(max = 512) String issuer,
                                       @NotBlank @Size(max = 255) String subject) { }
