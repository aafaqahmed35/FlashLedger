package com.flashledger.web;

import com.flashledger.domain.model.ReservationStatus;
import com.flashledger.service.InventoryService;
import com.flashledger.web.dto.CreateHoldRequest;
import com.flashledger.web.dto.InventoryItemResponse;
import com.flashledger.web.dto.ReservationHoldResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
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
public class InventoryController {

    private final InventoryService inventoryService;

    public InventoryController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @GetMapping("/items")
    public List<InventoryItemResponse> listItems() {
        return inventoryService.listItems().stream()
                .map(InventoryItemResponse::from)
                .toList();
    }

    @GetMapping("/holds")
    public List<ReservationHoldResponse> listHolds(@RequestParam(required = false) ReservationStatus status) {
        return inventoryService.listHolds(status).stream()
                .map(ReservationHoldResponse::from)
                .toList();
    }

    @PostMapping("/holds")
    public ResponseEntity<ReservationHoldResponse> createHold(@Valid @RequestBody CreateHoldRequest request) {
        ReservationHoldResponse response = ReservationHoldResponse.from(
                inventoryService.createHold(
                        request.itemId(),
                        request.userId(),
                        request.quantity(),
                        request.resolvedTtlSeconds()
                )
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/holds/{holdId}/release")
    public ResponseEntity<ReservationHoldResponse> releaseHold(@PathVariable UUID holdId) {
        return ResponseEntity.ok(ReservationHoldResponse.from(inventoryService.releaseHold(holdId)));
    }
}
