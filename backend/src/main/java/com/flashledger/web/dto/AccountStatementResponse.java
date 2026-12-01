package com.flashledger.web.dto;

import com.flashledger.domain.model.Posting;
import com.flashledger.domain.model.PostingDirection;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record AccountStatementResponse(
        UUID accountId,
        List<StatementPostingItem> items,
        boolean hasMore,
        OffsetDateTime nextBeforeCreatedAt,
        UUID nextBeforeId
) {
    public record StatementPostingItem(
            UUID id,
            UUID journalEntryId,
            String referenceId,
            String description,
            PostingDirection direction,
            long amountCents,
            OffsetDateTime createdAt
    ) {
        public static StatementPostingItem from(Posting posting) {
            return new StatementPostingItem(
                    posting.getId(),
                    posting.getJournalEntry().getId(),
                    posting.getJournalEntry().getReferenceId(),
                    posting.getJournalEntry().getDescription(),
                    posting.getDirection(),
                    posting.getAmountCents(),
                    posting.getCreatedAt()
            );
        }
    }
}
