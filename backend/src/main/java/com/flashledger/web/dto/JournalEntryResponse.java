package com.flashledger.web.dto;

import com.flashledger.domain.model.JournalEntry;
import com.flashledger.domain.model.JournalEntryStatus;
import com.flashledger.domain.model.Posting;
import com.flashledger.domain.model.PostingDirection;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record JournalEntryResponse(
        UUID id,
        String referenceId,
        String description,
        JournalEntryStatus status,
        OffsetDateTime createdAt,
        List<PostingDetail> postings
) {
    public record PostingDetail(
            UUID id,
            UUID accountId,
            String ownerId,
            PostingDirection direction,
            long amountCents,
            OffsetDateTime createdAt
    ) {
        public static PostingDetail from(Posting posting) {
            return new PostingDetail(
                    posting.getId(),
                    posting.getAccount().getId(),
                    posting.getAccount().getOwnerId(),
                    posting.getDirection(),
                    posting.getAmountCents(),
                    posting.getCreatedAt()
            );
        }
    }

    public static JournalEntryResponse from(JournalEntry entry, List<Posting> postings) {
        return new JournalEntryResponse(
                entry.getId(),
                entry.getReferenceId(),
                entry.getDescription(),
                entry.getStatus(),
                entry.getCreatedAt(),
                postings.stream().map(PostingDetail::from).toList()
        );
    }
}
