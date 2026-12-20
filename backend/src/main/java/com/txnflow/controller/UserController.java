package com.txnflow.controller;

import com.txnflow.dto.CreateUserRequest;
import com.txnflow.model.User;
import com.txnflow.service.UserService;
import com.txnflow.model.TxnFlowOidcUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

@RestController
@RequestMapping("/api/users")
public class UserController {
    private final UserService users;
    public UserController(UserService users) { this.users = users; }
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public User create(@Valid @RequestBody CreateUserRequest request) { return users.create(request); }
    @GetMapping("/{userId}")
    public User get(@PathVariable long userId, @AuthenticationPrincipal TxnFlowOidcUser principal) {
        return users.get(userId, principal.userId());
    }
}
