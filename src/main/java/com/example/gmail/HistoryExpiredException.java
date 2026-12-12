package com.example.gmail;

import java.io.IOException;

final class HistoryExpiredException extends IOException {
    HistoryExpiredException(Throwable cause) {
        super("Gmail history cursor expired. Reconcile missed mail and reset the sync state; see README.", cause);
    }
}
