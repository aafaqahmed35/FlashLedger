package com.flashledger.domain.repository;

import com.flashledger.domain.model.InventoryItem;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InventoryRepository extends JpaRepository<InventoryItem, UUID> {

    Optional<InventoryItem> findBySku(String sku);

    List<InventoryItem> findAllByOrderBySkuAsc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM InventoryItem i WHERE i.id = :id")
    Optional<InventoryItem> findByIdForUpdate(@Param("id") UUID id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE inventory_items SET available_stock = available_stock - :qty, version = version + 1 "
                    + "WHERE id = :id AND available_stock >= :qty",
            nativeQuery = true
    )
    int decrementAvailableStock(@Param("id") UUID id, @Param("qty") int qty);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE inventory_items SET available_stock = available_stock + :qty, version = version + 1 "
                    + "WHERE id = :id AND available_stock + :qty <= total_stock",
            nativeQuery = true
    )
    int restoreAvailableStock(@Param("id") UUID id, @Param("qty") int qty);
}
