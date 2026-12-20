package com.txnflow;

import com.txnflow.dto.CreateUserRequest;
import com.txnflow.model.User;
import com.txnflow.repository.UserRepository;
import com.txnflow.service.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {
    @Mock UserRepository users;

    @Test
    void creationPreservesNameTrimmingAndEmailNormalization() {
        when(users.create("Test User", "test@example.test"))
                .thenReturn(new User(9, "Test User", "test@example.test", Instant.EPOCH));

        User created = new UserService(users).create(new CreateUserRequest(" Test User ", " TEST@Example.Test "));

        assertThat(created.email()).isEqualTo("test@example.test");
        verify(users).create("Test User", "test@example.test");
    }
}
