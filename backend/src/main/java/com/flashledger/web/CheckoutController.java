package com.flashledger.web;

import com.flashledger.service.CheckoutService;
import com.flashledger.web.dto.ConfirmHoldRequest;
import com.flashledger.web.dto.ConfirmHoldResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class CheckoutController {

    private final CheckoutService checkoutService;

    public CheckoutController(CheckoutService checkoutService) {
        this.checkoutService = checkoutService;
    }

    @PostMapping("/holds/{holdId}/confirm")
    public ResponseEntity<ConfirmHoldResponse> confirmHold(
            @PathVariable UUID holdId,
            @Valid @RequestBody ConfirmHoldRequest request) {
        return ResponseEntity.ok(
                ConfirmHoldResponse.from(
                        checkoutService.confirmHold(holdId, request.buyerAccountId(), request.merchantAccountId())
                )
        );
    }
}
