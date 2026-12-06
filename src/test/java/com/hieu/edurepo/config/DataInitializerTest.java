package com.hieu.edurepo.config;

import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DepartmentRepository;
import com.hieu.edurepo.repository.FacultyRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DataInitializerTest {
    @Test
    void retriesASeedConflictInAFreshTransaction() {
        var roles = mock(RoleRepository.class);
        var faculties = mock(FacultyRepository.class);
        var transactions = mock(PlatformTransactionManager.class);
        var losing = new SimpleTransactionStatus();
        var retry = new SimpleTransactionStatus();
        when(transactions.getTransaction(any())).thenReturn(losing, retry);
        doThrow(new DataIntegrityViolationException("Another instance inserted the seed"))
                .when(transactions).commit(losing);
        when(faculties.count()).thenReturn(1L);
        when(roles.findByName(any())).thenAnswer(call -> Optional.of(new Role(call.getArgument(0))));
        var initializer = new DataInitializer(roles, mock(UserRepository.class), faculties,
                mock(DepartmentRepository.class), mock(PasswordEncoder.class), transactions, "", "", "", "");

        initializer.run();

        verify(transactions).commit(retry);
        verify(roles, times(2)).findByName(RoleName.ADMIN);
    }
}
