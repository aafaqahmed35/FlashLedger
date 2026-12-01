package com.flashledger.web.dto;

import com.flashledger.domain.model.InventoryItem;
import java.util.UUID;

public record InventoryItemResponse(
        UUID id,
        String sku,
        String name,
        int totalStock,
        int availableStock,
        long priceCents,
        long version
) {
    public static InventoryItemResponse from(InventoryItem item) {
        return new InventoryItemResponse(
                item.getId(),
                item.getSku(),
                item.getName(),
                item.getTotalStock(),
                item.getAvailableStock(),
                item.getPriceCents(),
                item.getVersion()
        );
    }
}
