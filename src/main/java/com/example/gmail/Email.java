package com.example.gmail;

record Email(String id, String threadId, long receivedAtMillis, String fromAddress,
             String toAddress, String subject, String body) {}

record Classification(String category, String intent, boolean actionRequired) {}
