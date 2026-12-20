package com.txnflow.service;

import com.txnflow.dto.CreateUserRequest;
import com.txnflow.exception.DuplicateResourceException;
import com.txnflow.exception.ResourceNotFoundException;
import com.txnflow.model.User;
import com.txnflow.repository.UserRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

@Service
public class UserService {
    private final UserRepository users;
    public UserService(UserRepository users) { this.users = users; }

    public User create(CreateUserRequest request) {
        try { return users.create(request.name().trim(), request.email().trim().toLowerCase()); }
        catch (DuplicateKeyException ex) { throw new DuplicateResourceException("Email is already registered"); }
    }

    public User get(long userId, long authenticatedUserId) {
        if (userId != authenticatedUserId) throw new ResourceNotFoundException("User not found");
        return users.findById(userId).orElseThrow(() -> new ResourceNotFoundException("User not found"));
    }
}
