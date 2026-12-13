package org.example.repository;

import org.example.dto.AccountCredential;
import org.example.dto.AccountRecord;
import org.example.dto.NewCustomer;
import org.example.entity.AccountStatus;
import org.example.entity.User;
import org.example.service.AccountPersistenceException;
import org.example.service.DuplicateAccountException;
import org.example.shared.api.Role;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.Optional;

@Repository
public class MySqlAccountRepository implements AccountRepository {
    private static final int MYSQL_DUPLICATE_KEY = 1062;

    private final UserRepository userRepository;

    public MySqlAccountRepository(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsByEmailOrPhone(String email, String phone) {
        try {
            return userRepository.existsByEmailOrPhone(email, phone);
        } catch (ConcurrencyFailureException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new AccountPersistenceException(e);
        }
    }

    @Override
    @Transactional
    public AccountRecord createCustomer(NewCustomer input) {
        try {
            User row = new User();
            row.setFullName(input.fullName());
            row.setEmail(input.email());
            row.setPhone(input.phone());
            row.setPasswordHash(input.passwordHash());
            row.setRole("CUSTOMER");
            row.setStatus("ACTIVE");
            return map(userRepository.saveAndFlush(row));
        } catch (ConcurrencyFailureException e) {
            throw e;
        } catch (RuntimeException e) {
            if (isDuplicateUserConstraint(e)) {
                throw new DuplicateAccountException();
            }
            throw new AccountPersistenceException(e);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AccountCredential> findCredentialByEmail(String email) {
        try {
            return userRepository.findByEmail(email)
                    .map(row -> new AccountCredential(map(row), row.getPasswordHash()));
        } catch (ConcurrencyFailureException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new AccountPersistenceException(e);
        }
    }

    private static boolean isDuplicateUserConstraint(Throwable root) {
        for (Throwable cause = root; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getErrorCode() == MYSQL_DUPLICATE_KEY) {
                String message = sql.getMessage();
                if (message != null && (message.contains("uq_users_email") || message.contains("uq_users_phone"))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static AccountRecord map(User row) {
        return new AccountRecord(
                row.getId().toString(),
                row.getFullName(),
                row.getEmail(),
                row.getPhone(),
                Role.valueOf(row.getRole()),
                AccountStatus.valueOf(row.getStatus()));
    }
}
