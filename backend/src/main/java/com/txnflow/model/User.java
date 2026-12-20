package com.txnflow.model;

import java.time.Instant;

public record User(long userId, String name, String email, Instant createdAt) { }
