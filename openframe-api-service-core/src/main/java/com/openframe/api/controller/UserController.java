package com.openframe.api.controller;

import com.openframe.api.dto.user.UpdateUserRequest;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.dto.user.UserPageResponse;
import com.openframe.api.service.user.UserService;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;

@RequiresPermission(Permissions.USERS_AND_ROLES_VIEW)
@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    @GetMapping
    @ResponseStatus(HttpStatus.OK)
    public UserPageResponse listUsers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return userService.listUsers(page, size);
    }

    @GetMapping("/{id}")
    @ResponseStatus(HttpStatus.OK)
    public UserResponse getUserById(@PathVariable String id) {
        return userService.getUserById(id);
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.OK)
    @PreAuthorize("hasAuthority('USERS_AND_ROLES_MANAGE') or @userAccess.isSelf(#id, authentication)")
    public UserResponse updateUserById(
            @PathVariable String id,
            @Valid @RequestBody UpdateUserRequest request
    ) {
        return userService.updateUser(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('USERS_AND_ROLES_MANAGE') or @userAccess.isSelf(#id, authentication)")
    public void deleteUser(@PathVariable String id,
                           @AuthenticationPrincipal AuthPrincipal principal) {
        if (principal.getId().equals(id)) {
            userService.deleteOwnAccount(id);
            return;
        }
        userService.deleteUser(id);
    }

    @PostMapping("/{id}/transfer-ownership")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresPermission(Permissions.OWNERSHIP_TRANSFER)
    public void transferOwnership(@PathVariable String id,
                                  @AuthenticationPrincipal AuthPrincipal principal) {
        userService.transferOwnership(id, principal.getId());
    }
}


