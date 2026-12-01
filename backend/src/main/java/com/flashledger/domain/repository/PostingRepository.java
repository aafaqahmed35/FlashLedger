package com.flashledger.domain.repository;

import com.flashledger.domain.model.Posting;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PostingRepository extends JpaRepository<Posting, UUID> {

    List<Posting> findByJournalEntryId(UUID journalEntryId);

    List<Posting> findByAccountIdOrderByCreatedAtDesc(UUID accountId);
}
