package com.flashledger.web.dto;

import com.flashledger.domain.model.Account;
import com.flashledger.domain.model.AccountType;
import java.time.OffsetDateTime;
import java.util.UUID;

public record AccountResponse(
        UUID id,
        String ownerId,
        AccountType accountType,
        String currency,
        long balanceCents,
        long version,
        OffsetDateTime createdAt
) {
    public static AccountResponse from(Account account) {
        return new AccountResponse(
                account.getId(),
                account.getOwnerId(),
                account.getAccountType(),
                account.getCurrency(),
                account.getBalanceCents(),
                account.getVersion(),
                account.getCreatedAt()
        );
    }
}
