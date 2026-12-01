package com.flashledger.web;

import com.flashledger.service.CheckoutService;
import com.flashledger.service.IdempotencyService;
import com.flashledger.web.dto.ConfirmHoldRequest;
import com.flashledger.web.dto.ConfirmHoldResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class CheckoutController {

    private final CheckoutService checkoutService;
    private final IdempotencyService idempotencyService;

    public CheckoutController(CheckoutService checkoutService, IdempotencyService idempotencyService) {
        this.checkoutService = checkoutService;
        this.idempotencyService = idempotencyService;
    }

    @PostMapping("/holds/{holdId}/confirm")
    public ResponseEntity<ConfirmHoldResponse> confirmHold(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @PathVariable UUID holdId,
            @Valid @RequestBody ConfirmHoldRequest request) {
        ConfirmHoldResponse response = idempotencyService.executeIdempotent(
                idempotencyKey,
                "confirm-hold:" + holdId,
                ConfirmHoldResponse.class,
                () -> ConfirmHoldResponse.from(
                        checkoutService.confirmHold(holdId, request.buyerAccountId(), request.merchantAccountId())
                )
        );
        return ResponseEntity.ok(response);
    }
}
