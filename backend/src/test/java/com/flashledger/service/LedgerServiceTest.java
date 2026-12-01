package com.flashledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flashledger.domain.model.Account;
import com.flashledger.domain.model.AccountType;
import com.flashledger.domain.model.JournalEntry;
import com.flashledger.domain.model.JournalEntryStatus;
import com.flashledger.domain.model.OutboxEvent;
import com.flashledger.domain.model.OutboxStatus;
import com.flashledger.domain.model.PostingDirection;
import com.flashledger.domain.repository.AccountRepository;
import com.flashledger.domain.repository.JournalEntryRepository;
import com.flashledger.domain.repository.OutboxEventRepository;
import com.flashledger.domain.repository.PostingRepository;
import com.flashledger.exception.InsufficientFundsException;
import com.flashledger.exception.ResourceNotFoundException;
import com.flashledger.exception.UnbalancedJournalEntryException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LedgerServiceTest {

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private JournalEntryRepository journalEntryRepository;

    @Mock
    private PostingRepository postingRepository;

    @Mock
    private OutboxEventRepository outboxEventRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private LedgerService ledgerService;

    @BeforeEach
    void setUp() {
        ledgerService = new LedgerService(
                accountRepository,
                journalEntryRepository,
                postingRepository,
                outboxEventRepository,
                objectMapper
        );
    }

    @Test
    void postBalancedEntryPersistsPostingsUpdatesBalancesAndEmitsOutbox() throws Exception {
        UUID buyerId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID revenueId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        Account buyer = new Account(buyerId, "user-alice", AccountType.LIABILITY, "USD", 250000L);
        Account revenue = new Account(revenueId, "platform", AccountType.REVENUE, "USD", 0L);

        when(accountRepository.findAllByIdInForUpdate(List.of(buyerId, revenueId)))
                .thenReturn(List.of(buyer, revenue));
        when(journalEntryRepository.save(any(JournalEntry.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(outboxEventRepository.save(any(OutboxEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        JournalEntry entry = ledgerService.postBalancedEntry(
                "TX-100",
                "Flash drop settlement",
                List.of(
                        new PostingCommand(buyerId, PostingDirection.DEBIT, 199900L),
                        new PostingCommand(revenueId, PostingDirection.CREDIT, 199900L)
                )
        );

        assertThat(entry.getStatus()).isEqualTo(JournalEntryStatus.POSTED);
        assertThat(entry.getReferenceId()).isEqualTo("TX-100");
        assertThat(entry.getPostings()).hasSize(2);
        assertThat(buyer.getBalanceCents()).isEqualTo(50100L);
        assertThat(revenue.getBalanceCents()).isEqualTo(199900L);

        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(outboxCaptor.capture());
        OutboxEvent event = outboxCaptor.getValue();
        assertThat(event.getAggregateType()).isEqualTo("JOURNAL_ENTRY");
        assertThat(event.getEventType()).isEqualTo("LEDGER_POSTED");
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING);

        JsonNode payload = objectMapper.readTree(event.getPayload());
        assertThat(payload.get("referenceId").asText()).isEqualTo("TX-100");
        assertThat(payload.get("totalAmountCents").asLong()).isEqualTo(199900L);
        assertThat(payload.get("currency").asText()).isEqualTo("USD");
        assertThat(payload.get("postings")).hasSize(2);
    }

    @Test
    void postBalancedEntryRejectsUnbalancedPostings() {
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();

        assertThatThrownBy(() -> ledgerService.postBalancedEntry(
                "TX-BAD",
                "Mismatch",
                List.of(
                        new PostingCommand(a1, PostingDirection.DEBIT, 1000L),
                        new PostingCommand(a2, PostingDirection.CREDIT, 900L)
                )
        )).isInstanceOf(UnbalancedJournalEntryException.class);

        verify(accountRepository, never()).findAllByIdInForUpdate(any());
        verify(journalEntryRepository, never()).save(any());
    }

    @Test
    void postBalancedEntryLocksAccountsInAscendingUuidOrder() {
        UUID higherId = UUID.fromString("77777777-7777-7777-7777-777777777777");
        UUID lowerId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        Account asset = new Account(higherId, "platform", AccountType.ASSET, "USD", 50000L);
        Account escrow = new Account(lowerId, "escrow", AccountType.ESCROW, "USD", 0L);

        when(accountRepository.findAllByIdInForUpdate(List.of(lowerId, higherId)))
                .thenReturn(List.of(escrow, asset));
        when(journalEntryRepository.save(any(JournalEntry.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(outboxEventRepository.save(any(OutboxEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ledgerService.postBalancedEntry(
                "TX-SORT",
                "Lock order check",
                List.of(
                        new PostingCommand(higherId, PostingDirection.DEBIT, 5000L),
                        new PostingCommand(lowerId, PostingDirection.CREDIT, 5000L)
                )
        );

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<UUID>> idsCaptor = ArgumentCaptor.forClass(List.class);
        verify(accountRepository).findAllByIdInForUpdate(idsCaptor.capture());
        assertThat(idsCaptor.getValue()).containsExactly(lowerId, higherId);
        assertThat(asset.getBalanceCents()).isEqualTo(55000L);
        assertThat(escrow.getBalanceCents()).isEqualTo(5000L);
    }

    @Test
    void postBalancedEntryRejectsOverdraftOnNonRevenueAccount() {
        UUID buyerId = UUID.fromString("00000000-0000-0000-0000-000000000010");
        UUID merchantId = UUID.fromString("00000000-0000-0000-0000-000000000020");
        Account buyer = new Account(buyerId, "user-bob", AccountType.LIABILITY, "USD", 1000L);
        Account merchant = new Account(merchantId, "platform", AccountType.REVENUE, "USD", 0L);

        when(accountRepository.findAllByIdInForUpdate(List.of(buyerId, merchantId)))
                .thenReturn(List.of(buyer, merchant));

        assertThatThrownBy(() -> ledgerService.postBalancedEntry(
                "TX-NSF",
                "Overdraft",
                List.of(
                        new PostingCommand(buyerId, PostingDirection.DEBIT, 5000L),
                        new PostingCommand(merchantId, PostingDirection.CREDIT, 5000L)
                )
        )).isInstanceOf(InsufficientFundsException.class);

        verify(journalEntryRepository, never()).save(any());
        verify(outboxEventRepository, never()).save(any());
    }

    @Test
    void postBalancedEntryThrowsNotFoundWhenAccountMissing() {
        UUID presentId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID missingId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        Account present = new Account(presentId, "user-alice", AccountType.LIABILITY, "USD", 10000L);

        when(accountRepository.findAllByIdInForUpdate(List.of(presentId, missingId)))
                .thenReturn(List.of(present));

        assertThatThrownBy(() -> ledgerService.postBalancedEntry(
                "TX-MISSING",
                "Missing account",
                List.of(
                        new PostingCommand(presentId, PostingDirection.DEBIT, 1000L),
                        new PostingCommand(missingId, PostingDirection.CREDIT, 1000L)
                )
        )).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void postBalancedEntryRejectsCurrencyMismatch() {
        UUID usdId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID eurId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        Account usd = new Account(usdId, "user-alice", AccountType.LIABILITY, "USD", 10000L);
        Account eur = new Account(eurId, "platform", AccountType.REVENUE, "EUR", 0L);

        when(accountRepository.findAllByIdInForUpdate(List.of(usdId, eurId)))
                .thenReturn(List.of(usd, eur));

        assertThatThrownBy(() -> ledgerService.postBalancedEntry(
                "TX-FX",
                "Currency mismatch",
                List.of(
                        new PostingCommand(usdId, PostingDirection.DEBIT, 1000L),
                        new PostingCommand(eurId, PostingDirection.CREDIT, 1000L)
                )
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Currency mismatch");
    }
}
