package com.flashledger.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class DomainModelTest {

    @Test
    void journalEntryLinksPostingsWithMinorUnits() {
        Account buyer = new Account(UUID.randomUUID(), "user-alice", AccountType.LIABILITY, "USD", 250000L);
        Account escrow = new Account(UUID.randomUUID(), "platform", AccountType.ESCROW, "USD", 0L);

        JournalEntry entry = new JournalEntry(UUID.randomUUID(), "ref-1", "Hold funds", JournalEntryStatus.POSTED);
        entry.addPosting(new Posting(UUID.randomUUID(), buyer, PostingDirection.DEBIT, 199900L));
        entry.addPosting(new Posting(UUID.randomUUID(), escrow, PostingDirection.CREDIT, 199900L));

        assertThat(entry.getPostings()).hasSize(2);
        long debits = entry.getPostings().stream()
                .filter(p -> p.getDirection() == PostingDirection.DEBIT)
                .mapToLong(Posting::getAmountCents)
                .sum();
        long credits = entry.getPostings().stream()
                .filter(p -> p.getDirection() == PostingDirection.CREDIT)
                .mapToLong(Posting::getAmountCents)
                .sum();
        assertThat(debits).isEqualTo(credits);
    }
}
