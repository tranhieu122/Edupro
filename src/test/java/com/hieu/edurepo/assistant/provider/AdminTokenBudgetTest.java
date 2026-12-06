package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class AdminTokenBudgetTest {
    @AfterEach void clearAuthentication() { SecurityContextHolder.clearContext(); }

    @Test void onlyAuthenticatedActiveAdminReceivesLargerBudgetEvenWhenBudgetWasCreatedBeforeAuthentication() {
        var properties = new AssistantProperties();
        var budget = new AssistantWorkflowBudget.Budget(properties);
        assertFalse(budget.canAfford(0, 26000, Duration.ZERO));

        var user = new User();
        user.setEnabled(true);
        user.setRoles(Set.of(new Role(RoleName.ADMIN)));
        var principal = CustomUserPrincipal.from(user);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        assertTrue(AssistantWorkflowBudget.isAdminRequest());
        assertTrue(budget.canAfford(0, 26000, Duration.ZERO));

        user.setRoles(Set.of(new Role(RoleName.USER)));
        principal = CustomUserPrincipal.from(user);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        assertFalse(AssistantWorkflowBudget.isAdminRequest());
        assertFalse(budget.canAfford(0, 26000, Duration.ZERO));
    }
}
