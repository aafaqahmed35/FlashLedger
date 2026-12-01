package com.flashledger.web;

import com.flashledger.domain.model.JournalEntry;
import com.flashledger.service.LedgerService;
import com.flashledger.web.dto.AccountResponse;
import com.flashledger.web.dto.AccountStatementResponse;
import com.flashledger.web.dto.JournalEntryResponse;
import com.flashledger.web.dto.TransferRequest;
import jakarta.validation.Valid;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class LedgerController {

    private final LedgerService ledgerService;

    public LedgerController(LedgerService ledgerService) {
        this.ledgerService = ledgerService;
    }

    @GetMapping("/accounts")
    public List<AccountResponse> listAccounts() {
        return ledgerService.listAccounts().stream()
                .map(AccountResponse::from)
                .toList();
    }

    @GetMapping("/accounts/{accountId}/statement")
    public AccountStatementResponse getAccountStatement(
            @PathVariable UUID accountId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime beforeCreatedAt,
            @RequestParam(required = false) UUID beforeId,
            @RequestParam(defaultValue = "20") int limit) {
        return ledgerService.getAccountStatement(accountId, beforeCreatedAt, beforeId, limit);
    }

    @GetMapping("/journal-entries")
    public List<JournalEntryResponse> listJournalEntries() {
        return ledgerService.listRecentJournalEntries();
    }

    @PostMapping("/transfers")
    public ResponseEntity<JournalEntryResponse> createTransfer(@Valid @RequestBody TransferRequest request) {
        JournalEntry entry = ledgerService.postBalancedEntry(
                request.referenceId(),
                request.description(),
                request.postings()
        );
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(JournalEntryResponse.from(entry, entry.getPostings()));
    }
}
