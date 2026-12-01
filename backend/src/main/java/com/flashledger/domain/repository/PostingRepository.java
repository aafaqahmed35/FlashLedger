package com.flashledger.domain.repository;

import com.flashledger.domain.model.Posting;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PostingRepository extends JpaRepository<Posting, UUID> {

    List<Posting> findByJournalEntryId(UUID journalEntryId);

    List<Posting> findByAccountIdOrderByCreatedAtDesc(UUID accountId);

    @Query("SELECT p FROM Posting p JOIN FETCH p.account WHERE p.journalEntry.id IN :entryIds ORDER BY p.createdAt ASC, p.id ASC")
    List<Posting> findWithAccountByJournalEntryIdIn(@Param("entryIds") Collection<UUID> entryIds);

    @Query("""
            SELECT p FROM Posting p
            JOIN FETCH p.journalEntry
            WHERE p.account.id = :accountId
            ORDER BY p.createdAt DESC, p.id DESC
            """)
    List<Posting> findStatementPage(
            @Param("accountId") UUID accountId,
            Pageable pageable
    );

    @Query("""
            SELECT p FROM Posting p
            JOIN FETCH p.journalEntry
            WHERE p.account.id = :accountId
              AND (p.createdAt < :beforeCreatedAt
                   OR (p.createdAt = :beforeCreatedAt AND p.id < :beforeId))
            ORDER BY p.createdAt DESC, p.id DESC
            """)
    List<Posting> findStatementPageBefore(
            @Param("accountId") UUID accountId,
            @Param("beforeCreatedAt") OffsetDateTime beforeCreatedAt,
            @Param("beforeId") UUID beforeId,
            Pageable pageable
    );
}
