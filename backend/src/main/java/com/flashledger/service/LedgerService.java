package com.flashledger.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flashledger.domain.model.Account;
import com.flashledger.domain.model.AccountType;
import com.flashledger.domain.model.JournalEntry;
import com.flashledger.domain.model.JournalEntryStatus;
import com.flashledger.domain.model.OutboxEvent;
import com.flashledger.domain.model.OutboxStatus;
import com.flashledger.domain.model.Posting;
import com.flashledger.domain.model.PostingDirection;
import com.flashledger.domain.repository.AccountRepository;
import com.flashledger.domain.repository.JournalEntryRepository;
import com.flashledger.domain.repository.OutboxEventRepository;
import com.flashledger.domain.repository.PostingRepository;
import com.flashledger.exception.InsufficientFundsException;
import com.flashledger.exception.ResourceNotFoundException;
import com.flashledger.exception.UnbalancedJournalEntryException;
import com.flashledger.web.dto.AccountStatementResponse;
import com.flashledger.web.dto.JournalEntryResponse;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerService {

    private final AccountRepository accountRepository;
    private final JournalEntryRepository journalEntryRepository;
    private final PostingRepository postingRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public LedgerService(
            AccountRepository accountRepository,
            JournalEntryRepository journalEntryRepository,
            PostingRepository postingRepository,
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper) {
        this.accountRepository = accountRepository;
        this.journalEntryRepository = journalEntryRepository;
        this.postingRepository = postingRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<Account> listAccounts() {
        return accountRepository.findAllByOrderByOwnerIdAscAccountTypeAsc();
    }

    @Transactional(readOnly = true)
    public AccountStatementResponse getAccountStatement(
            UUID accountId,
            OffsetDateTime beforeCreatedAt,
            UUID beforeId,
            int limit) {
        if (!accountRepository.existsById(accountId)) {
            throw new ResourceNotFoundException("Account not found: " + accountId);
        }
        if ((beforeCreatedAt == null) != (beforeId == null)) {
            throw new IllegalArgumentException("Both beforeCreatedAt and beforeId must be provided together");
        }
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }

        PageRequest pageRequest = PageRequest.of(0, limit + 1);
        List<Posting> fetched = beforeCreatedAt == null
                ? postingRepository.findStatementPage(accountId, pageRequest)
                : postingRepository.findStatementPageBefore(accountId, beforeCreatedAt, beforeId, pageRequest);

        boolean hasMore = fetched.size() > limit;
        List<Posting> pageRows = hasMore ? fetched.subList(0, limit) : fetched;
        List<AccountStatementResponse.StatementPostingItem> items = pageRows.stream()
                .map(AccountStatementResponse.StatementPostingItem::from)
                .toList();

        OffsetDateTime nextCreatedAt = null;
        UUID nextId = null;
        if (hasMore && !items.isEmpty()) {
            AccountStatementResponse.StatementPostingItem last = items.getLast();
            nextCreatedAt = last.createdAt();
            nextId = last.id();
        }
        return new AccountStatementResponse(accountId, items, hasMore, nextCreatedAt, nextId);
    }

    @Transactional(readOnly = true)
    public List<JournalEntryResponse> listRecentJournalEntries() {
        List<JournalEntry> entries = journalEntryRepository.findTop50ByOrderByCreatedAtDesc();
        if (entries.isEmpty()) {
            return List.of();
        }

        List<UUID> entryIds = entries.stream().map(JournalEntry::getId).toList();
        Map<UUID, List<Posting>> postingsByEntry = postingRepository.findWithAccountByJournalEntryIdIn(entryIds)
                .stream()
                .collect(Collectors.groupingBy(p -> p.getJournalEntry().getId()));

        return entries.stream()
                .map(entry -> JournalEntryResponse.from(
                        entry,
                        postingsByEntry.getOrDefault(entry.getId(), List.of())
                ))
                .toList();
    }

    @Transactional
    public JournalEntry postBalancedEntry(String referenceId, String description, List<PostingCommand> commands) {
        validatePostingInputs(referenceId, description, commands);

        long debitSum = 0L;
        long creditSum = 0L;
        for (PostingCommand command : commands) {
            if (command.direction() == PostingDirection.DEBIT) {
                debitSum = Math.addExact(debitSum, command.amountCents());
            } else {
                creditSum = Math.addExact(creditSum, command.amountCents());
            }
        }
        if (debitSum != creditSum) {
            throw new UnbalancedJournalEntryException(
                    "Unbalanced journal entry: DEBIT sum (" + debitSum + ") != CREDIT sum (" + creditSum + ")"
            );
        }

        List<UUID> sortedAccountIds = commands.stream()
                .map(PostingCommand::accountId)
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();

        List<Account> lockedAccounts = accountRepository.findAllByIdInForUpdate(sortedAccountIds);
        Map<UUID, Account> accountsById = lockedAccounts.stream()
                .collect(Collectors.toMap(Account::getId, Function.identity()));

        for (UUID requestedId : sortedAccountIds) {
            if (!accountsById.containsKey(requestedId)) {
                throw new ResourceNotFoundException("Account not found: " + requestedId);
            }
        }

        String currency = lockedAccounts.getFirst().getCurrency();
        for (Account account : lockedAccounts) {
            if (!Objects.equals(currency, account.getCurrency())) {
                throw new IllegalArgumentException(
                        "Currency mismatch across accounts: expected " + currency + " but got " + account.getCurrency()
                );
            }
        }

        UUID entryId = UUID.randomUUID();
        JournalEntry entry = new JournalEntry(entryId, referenceId.trim(), description.trim(), JournalEntryStatus.POSTED);

        List<Map<String, Object>> postingSummaries = new ArrayList<>(commands.size());
        for (PostingCommand command : commands) {
            Account account = accountsById.get(command.accountId());
            long updatedBalance = applyBalanceChange(account, command.direction(), command.amountCents());
            account.setBalanceCents(updatedBalance);

            UUID postingId = UUID.randomUUID();
            Posting posting = new Posting(postingId, account, command.direction(), command.amountCents());
            entry.addPosting(posting);

            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("postingId", postingId);
            summary.put("accountId", account.getId());
            summary.put("direction", command.direction().name());
            summary.put("amountCents", command.amountCents());
            postingSummaries.add(summary);
        }

        for (Account account : lockedAccounts) {
            if (account.getAccountType() != AccountType.REVENUE && account.getBalanceCents() < 0) {
                throw new InsufficientFundsException(
                        "Insufficient funds in account " + account.getId()
                                + " (" + account.getOwnerId() + "): resulting balance " + account.getBalanceCents()
                );
            }
        }

        accountRepository.saveAll(lockedAccounts);
        JournalEntry savedEntry = journalEntryRepository.save(entry);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("journalEntryId", savedEntry.getId());
        payload.put("referenceId", savedEntry.getReferenceId());
        payload.put("totalAmountCents", debitSum);
        payload.put("currency", currency);
        payload.put("postings", postingSummaries);

        outboxEventRepository.save(new OutboxEvent(
                UUID.randomUUID(),
                "JOURNAL_ENTRY",
                savedEntry.getId().toString(),
                "LEDGER_POSTED",
                serializePayload(payload),
                OutboxStatus.PENDING
        ));

        return savedEntry;
    }

    private void validatePostingInputs(String referenceId, String description, List<PostingCommand> commands) {
        if (referenceId == null || referenceId.isBlank()) {
            throw new IllegalArgumentException("referenceId is required");
        }
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException("description is required");
        }
        if (commands == null || commands.size() < 2) {
            throw new IllegalArgumentException("At least 2 postings are required for a balanced journal entry");
        }
        for (PostingCommand command : commands) {
            if (command == null || command.accountId() == null || command.direction() == null) {
                throw new IllegalArgumentException("Each posting must include accountId and direction");
            }
            if (command.amountCents() <= 0) {
                throw new IllegalArgumentException("Posting amountCents must be strictly positive");
            }
        }
    }

    private long applyBalanceChange(Account account, PostingDirection direction, long amountCents) {
        boolean increases = switch (account.getAccountType()) {
            case ASSET -> direction == PostingDirection.DEBIT;
            case LIABILITY, REVENUE, ESCROW -> direction == PostingDirection.CREDIT;
        };
        return increases
                ? Math.addExact(account.getBalanceCents(), amountCents)
                : Math.subtractExact(account.getBalanceCents(), amountCents);
    }

    private String serializePayload(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize outbox payload", ex);
        }
    }
}
