package com.flashledger.web.dto;

import com.flashledger.service.PostingCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

public record TransferRequest(
        @NotBlank(message = "referenceId is required")
        String referenceId,

        @NotBlank(message = "description is required")
        String description,

        @NotEmpty(message = "postings must not be empty")
        @Size(min = 2, message = "at least 2 postings are required")
        @Valid
        List<PostingCommand> postings
) {
}
