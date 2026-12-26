package com.restaurant.api.security;

import com.restaurant.api.constant.UserRole;
import com.restaurant.api.entity.User;
import com.restaurant.api.exception.ApiException;
import com.restaurant.api.exception.ErrorCode;
import com.restaurant.api.repository.restaurant.RestaurantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Tenant isolation: decides whether the caller may act on a given restaurant.
 *
 * <p>A platform ADMIN may act on every restaurant; anyone else only on the one
 * they own. Every staff-side operation must pass through {@link #requireAccess}
 * using the restaurant code stored on the loaded resource — never one that the
 * client merely claims the resource belongs to.
 */
@Component
@RequiredArgsConstructor
public class RestaurantAccessGuard {

    private final RestaurantRepository restaurantRepository;

    /** The logged-in user, or empty for anonymous customer requests. */
    public Optional<User> currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof CustomUserDetails details) {
            return Optional.of(details.getUser());
        }
        return Optional.empty();
    }

    public boolean canAccess(String restaurantCode) {
        User user = currentUser().orElse(null);
        if (user == null) return false;
        if (user.getRole() == UserRole.ADMIN) return true;
        if (restaurantCode == null || restaurantCode.isBlank()) return false;
        return restaurantRepository.findByUserCode(user.getCode())
                .map(restaurant -> restaurant.getCode().equals(restaurantCode))
                .orElse(false);
    }

    /** A blank code (an unscoped search) is refused for everyone except ADMIN. */
    public void requireAccess(String restaurantCode) {
        if (!canAccess(restaurantCode)) {
            throw new ApiException(ErrorCode.ACCESS_DENIED);
        }
    }

    public void requireSelfOrAdmin(String userCode) {
        boolean allowed = currentUser()
                .map(user -> user.getRole() == UserRole.ADMIN || user.getCode().equals(userCode))
                .orElse(false);
        if (!allowed) {
            throw new ApiException(ErrorCode.ACCESS_DENIED);
        }
    }
}
