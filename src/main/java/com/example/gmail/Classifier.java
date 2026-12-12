package com.example.gmail;

interface Classifier {
    Classification classify(Email email) throws Exception;
}
