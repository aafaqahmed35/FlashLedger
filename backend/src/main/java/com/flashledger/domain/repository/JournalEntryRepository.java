package com.flashledger.domain.repository;

import com.flashledger.domain.model.JournalEntry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface JournalEntryRepository extends JpaRepository<JournalEntry, UUID> {

    Optional<JournalEntry> findByReferenceId(String referenceId);

    List<JournalEntry> findTop50ByOrderByCreatedAtDesc();
}
