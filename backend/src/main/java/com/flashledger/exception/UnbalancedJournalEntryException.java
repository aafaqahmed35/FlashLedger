package com.flashledger.exception;

public class UnbalancedJournalEntryException extends RuntimeException {

    public UnbalancedJournalEntryException(String message) {
        super(message);
    }
}
